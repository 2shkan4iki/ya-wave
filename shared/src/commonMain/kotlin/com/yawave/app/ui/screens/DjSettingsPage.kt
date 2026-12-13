package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.audio.DjColorFilterType
import com.yawave.app.audio.DjDeckFilterMode
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjLimiterMode
import com.yawave.app.audio.DjMixEvaluator
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.audio.DjTempoSyncMode
import com.yawave.app.audio.DjTransitionPair
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.DjVolumeCurve
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

private val ColorOutVol = Color(0xFFFF6B4A)
private val ColorOutBass = Color(0xFFFF9F43)
private val ColorEchoWash = Color(0xFFA29BFE)
private val ColorInVol = Color(0xFF00D2D3)
private val ColorInBass = Color(0xFF1DD1A1)
private val ColorFilterSweep = Color(0xFFC56CF0)

internal fun formatDjSettingsStatus(state: AppUiState, strings: AppStrings): String {
    if (!state.djMix) return strings.settingsDjStatusOff
    val dj = state.djSettings
    if (dj.engineVersion == DjEngineVersion.V1) return strings.settingsDjStatusV1
    return strings.settingsDjStatusV2(
        preset = strings.djPresetLabel(dj.preset),
        durationText = formatDjSeconds(dj.durationSec, strings, alwaysDecimal = false),
    )
}

@Composable
internal fun DjSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val dj = state.djSettings

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        // Master toggle + conflict warning + live telemetry
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingItemRow(
                title = strings.settingsDjMix,
                description = strings.settingsDjMixDesc,
                toggle = true,
                checked = state.djMix,
                enabled = !state.crossfade,
                onClick = { store.setDjMix(!state.djMix) },
            )

            AnimatedVisibility(
                visible = state.crossfade,
                enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
            ) {
                DjCrossfadeConflictBanner(
                    onSwitchToDjMix = { store.setDjMix(true) },
                )
            }

            AnimatedVisibility(
                visible = state.djMix,
                enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
            ) {
                DjTelemetryBadgeRow(
                    active = state.djMix,
                    engineVersion = dj.engineVersion,
                )
            }
        }

        // Engine version segmented switcher
        DjEngineVersionSwitcher(
            selected = dj.engineVersion,
            onSelect = store::setDjEngineVersion,
        )

        if (dj.engineVersion == DjEngineVersion.V1) {
            DjV1SummaryCard(
                onUpgradeToV2 = { store.setDjEngineVersion(DjEngineVersion.V2) },
            )
        } else {
            DjV2StudioConsole(
                dj = dj,
                store = store,
            )
        }
    }
}

@Composable
private fun DjCrossfadeConflictBanner(
    onSwitchToDjMix: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(14.dp)
    val bg = colors.controlsColorAccentDefaultEnabled.copy(alpha = if (YaWaveTheme.isDark) 0.14f else 0.10f)
    val border = colors.controlsColorAccentDefaultEnabled.copy(alpha = 0.42f)

    val messageRow: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            YaIcon(
                icon = YaIconId.Exclamation,
                size = 16.dp,
                tint = colors.controlsColorAccentDefaultEnabled,
            )
            Text(
                text = strings.settingsDjCrossfadeConflict,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        if (maxWidth < 440.dp) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                messageRow(Modifier.fillMaxWidth())
                YaPillButton(
                    text = strings.settingsDjSwitchToDjMix,
                    onClick = onSwitchToDjMix,
                    primary = true,
                    height = 32.dp,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                messageRow(Modifier.weight(1f))
                YaPillButton(
                    text = strings.settingsDjSwitchToDjMix,
                    onClick = onSwitchToDjMix,
                    primary = true,
                    height = 32.dp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DjTelemetryBadgeRow(
    active: Boolean,
    engineVersion: DjEngineVersion,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors

    var detectedBpm by remember { mutableFloatStateOf(DjTelemetryBus.detectedBpm) }
    var bpmConfidence by remember { mutableFloatStateOf(DjTelemetryBus.bpmConfidence) }
    var isTransitionActive by remember { mutableStateOf(DjTelemetryBus.isTransitionActive) }

    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            detectedBpm = DjTelemetryBus.detectedBpm
            bpmConfidence = DjTelemetryBus.bpmConfidence
            isTransitionActive = DjTelemetryBus.isTransitionActive
            delay(500L)
        }
    }

    val isV2 = engineVersion == DjEngineVersion.V2
    val bpmText = if (detectedBpm > 0f && bpmConfidence >= 0.35f) {
        strings.settingsDjBpmValue(detectedBpm.roundToInt())
    } else {
        strings.settingsDjBpmUnknown
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DjStatusBadge(
            text = if (isV2) strings.settingsDjEngineBadgeV2 else strings.settingsDjEngineBadgeV1,
            bgColor = if (isV2) {
                colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.18f)
            } else {
                colors.controlsColorSecondaryDefaultEnabled
            },
            borderColor = if (isV2) {
                colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.50f)
            } else {
                colors.outlineColorPrimaryDisabled
            },
            textColor = if (isV2) {
                colors.controlsColorPrimaryDefaultEnabled
            } else {
                colors.controlsColorPrimaryTextEnabledVariant
            },
        )

        DjStatusBadge(
            text = bpmText,
            bgColor = colors.controlsColorSecondaryDefaultEnabled,
            borderColor = colors.outlineColorPrimaryDisabled,
            textColor = colors.controlsColorPrimaryTextEnabledVariant,
        )

        if (isTransitionActive) {
            DjMixingPulseBadge(text = strings.settingsDjTelemetryMixing)
        }
    }
}

@Composable
private fun DjStatusBadge(
    text: String,
    bgColor: Color,
    borderColor: Color,
    textColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(100.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(100.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun DjMixingPulseBadge(text: String) {
    val colors = YaWaveTheme.colors
    val transition = rememberInfiniteTransition(label = "djMixingPulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "djMixingPulseAlpha",
    )

    Row(
        modifier = Modifier
            .alpha(pulseAlpha)
            .clip(RoundedCornerShape(100.dp))
            .background(colors.controlsColorPrimaryDefaultEnabled)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(colors.controlsColorPrimaryOnDefaultEnabled),
        )
        Text(
            text = text,
            color = colors.controlsColorPrimaryOnDefaultEnabled,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun DjEngineVersionSwitcher(
    selected: DjEngineVersion,
    onSelect: (DjEngineVersion) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val outerShape = RoundedCornerShape(16.dp)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = strings.settingsDjEngineTitle,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(outerShape)
                .background(colors.controlsColorSecondaryDefaultEnabled)
                .border(1.dp, colors.outlineColorPrimaryDisabled, outerShape)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DjEngineTab(
                title = strings.settingsDjEngineV1Title,
                subtitle = strings.settingsDjEngineV1Subtitle,
                active = selected == DjEngineVersion.V1,
                onClick = { onSelect(DjEngineVersion.V1) },
                modifier = Modifier.weight(1f),
            )
            DjEngineTab(
                title = strings.settingsDjEngineV2Title,
                subtitle = strings.settingsDjEngineV2Subtitle,
                active = selected == DjEngineVersion.V2,
                onClick = { onSelect(DjEngineVersion.V2) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DjEngineTab(
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tabShape = RoundedCornerShape(12.dp)

    val bg by animateColorAsState(
        targetValue = when {
            active -> colors.controlsColorPrimaryDefaultEnabled
            hovered -> colors.controlsColorSecondaryDefaultHovered
            else -> Color.Transparent
        },
        animationSpec = tween(180),
    )
    val titleColor = if (active) {
        colors.controlsColorPrimaryOnDefaultEnabled
    } else {
        colors.controlsColorPrimaryTextEnabledVariant
    }
    val subColor = if (active) {
        colors.controlsColorPrimaryOnDefaultEnabled.copy(alpha = 0.84f)
    } else {
        colors.controlsColorPrimaryTextEnabled
    }

    Column(
        modifier = modifier
            .clip(tabShape)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            color = titleColor,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            color = subColor,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DjV1SummaryCard(
    onUpgradeToV2: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val cardBg = if (YaWaveTheme.isDark) {
        colors.surfaceColorPrimaryEnabledList
    } else {
        colors.backgroundColorPrimaryEnabledBasic
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardBg)
            .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = strings.settingsDjV1CardTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = strings.settingsDjV1CardDesc,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DjSpecRow(strings.settingsDjV1SpecDurationLabel, strings.settingsDjV1SpecDurationValue)
            DjSpecRow(strings.settingsDjV1SpecCrossLabel, strings.settingsDjV1SpecCrossValue)
            DjSpecRow(strings.settingsDjV1SpecSwapLabel, strings.settingsDjV1SpecSwapValue)
        }

        YaPillButton(
            text = strings.settingsDjUpgradeToV2,
            onClick = onUpgradeToV2,
            primary = true,
            height = 38.dp,
        )
    }
}

@Composable
private fun DjSpecRow(label: String, value: String) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = value,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DjV2StudioConsole(
    dj: DjMixSettings,
    store: AppStore,
) {
    val strings = LocalStrings.current

    fun editDebounced(transform: (DjMixSettings) -> DjMixSettings) {
        store.updateDjSettings(debounced = true) { cur ->
            transform(cur).copy(preset = DjPreset.Custom).sanitized()
        }
    }

    fun editImmediate(transform: (DjMixSettings) -> DjMixSettings) {
        store.updateDjSettings(debounced = false) { cur ->
            transform(cur).copy(preset = DjPreset.Custom).sanitized()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        DjTransitionVisualizer(dj = dj)

        // Preset selector + Reset bar
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.settingsDjPresetsTitle,
                    color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                DjCompactResetButton(
                    label = strings.reset,
                    onClick = store::resetDjSettings,
                )
            }

            SettingChipRow(
                title = "",
                options = DjPreset.entries.map(strings::djPresetLabel),
                selectedIndex = DjPreset.entries.indexOf(dj.preset).coerceAtLeast(0),
                onSelect = { idx ->
                    DjPreset.entries.getOrNull(idx)?.let(store::applyDjPreset)
                },
            )
        }

        // Section 1: Timing & Cueing (expanded by default)
        DjCollapsibleSection(
            title = strings.settingsDjSectionTiming,
            summary = "${formatDjSeconds(dj.durationSec, strings, false)} · -${formatDjSeconds(dj.earlyOutroOffsetSec, strings, false)} / +${formatDjSeconds(dj.cueInSkipSec, strings, false)}",
            initiallyExpanded = true,
        ) {
            DjFloatSlider(
                title = strings.settingsDjDuration,
                description = strings.settingsDjDurationDesc,
                value = dj.durationSec,
                min = 2f,
                max = 32f,
                step = 0.5f,
                valueLabel = formatDjSeconds(dj.durationSec, strings, alwaysDecimal = true),
                minLabel = formatDjSeconds(2f, strings, false),
                maxLabel = formatDjSeconds(32f, strings, false),
                onValueChange = { v -> editDebounced { it.copy(durationSec = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjEarlyOutro,
                description = strings.settingsDjEarlyOutroDesc,
                value = dj.earlyOutroOffsetSec,
                min = 0f,
                max = 15f,
                step = 0.5f,
                valueLabel = formatDjSeconds(dj.earlyOutroOffsetSec, strings, alwaysDecimal = true),
                minLabel = formatDjSeconds(0f, strings, false),
                maxLabel = formatDjSeconds(15f, strings, false),
                onValueChange = { v -> editDebounced { it.copy(earlyOutroOffsetSec = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjCueInSkip,
                description = strings.settingsDjCueInSkipDesc,
                value = dj.cueInSkipSec,
                min = 0f,
                max = 20f,
                step = 0.5f,
                valueLabel = formatDjSeconds(dj.cueInSkipSec, strings, alwaysDecimal = true),
                minLabel = formatDjSeconds(0f, strings, false),
                maxLabel = formatDjSeconds(20f, strings, false),
                onValueChange = { v -> editDebounced { it.copy(cueInSkipSec = v) } },
            )

            DjIntSlider(
                title = strings.settingsDjMinTrackLength,
                description = strings.settingsDjMinTrackLengthDesc,
                value = dj.minTrackLengthSec,
                min = 15,
                max = 90,
                step = 5,
                valueLabel = strings.secondsShort(dj.minTrackLengthSec),
                minLabel = strings.secondsShort(15),
                maxLabel = strings.secondsShort(90),
                onValueChange = { v -> editDebounced { it.copy(minTrackLengthSec = v) } },
            )

            SettingItemRow(
                title = strings.settingsDjSmartOutroTrim,
                description = strings.settingsDjSmartOutroTrimDesc,
                toggle = true,
                checked = dj.smartOutroTrim,
                onClick = { editImmediate { it.copy(smartOutroTrim = !it.smartOutroTrim) } },
            )

            SettingItemRow(
                title = strings.settingsDjMixOnManualSkip,
                description = strings.settingsDjMixOnManualSkipDesc,
                toggle = true,
                checked = dj.mixOnManualSkip,
                onClick = { editImmediate { it.copy(mixOnManualSkip = !it.mixOnManualSkip) } },
            )

            AnimatedVisibility(
                visible = dj.mixOnManualSkip,
                enter = expandVertically(tween(200)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(160)),
            ) {
                DjFloatSlider(
                    title = strings.settingsDjManualSkipDuration,
                    description = strings.settingsDjManualSkipDurationDesc,
                    value = dj.manualSkipDurationSec,
                    min = 1f,
                    max = 8f,
                    step = 0.5f,
                    valueLabel = formatDjSeconds(dj.manualSkipDurationSec, strings, alwaysDecimal = true),
                    minLabel = formatDjSeconds(1f, strings, false),
                    maxLabel = formatDjSeconds(8f, strings, false),
                    onValueChange = { v -> editDebounced { it.copy(manualSkipDurationSec = v) } },
                )
            }
        }

        // Section 2: Style & Volume Curves (expanded by default)
        DjCollapsibleSection(
            title = strings.settingsDjSectionCurves,
            summary = "${strings.djTransitionStyleLabel(dj.transitionStyle)} · ${strings.djVolumeCurveLabel(dj.volumeCurve)}",
            initiallyExpanded = true,
        ) {
            SettingChipRow(
                title = strings.settingsDjTransitionStyle,
                options = DjTransitionStyle.entries.map(strings::djTransitionStyleLabel),
                selectedIndex = DjTransitionStyle.entries.indexOf(dj.transitionStyle).coerceAtLeast(0),
                onSelect = { idx ->
                    DjTransitionStyle.entries.getOrNull(idx)?.let { style ->
                        editImmediate { it.copy(transitionStyle = style) }
                    }
                },
            )

            SettingChipRow(
                title = strings.settingsDjVolumeCurve,
                options = DjVolumeCurve.entries.map(strings::djVolumeCurveLabel),
                selectedIndex = DjVolumeCurve.entries.indexOf(dj.volumeCurve).coerceAtLeast(0),
                onSelect = { idx ->
                    DjVolumeCurve.entries.getOrNull(idx)?.let { curve ->
                        editImmediate { it.copy(volumeCurve = curve) }
                    }
                },
            )

            DjFloatSlider(
                title = strings.settingsDjCurveTension,
                description = strings.settingsDjCurveTensionDesc,
                value = dj.curveTension,
                min = -1f,
                max = 1f,
                step = 0.05f,
                valueLabel = formatSignedPercent(dj.curveTension),
                minLabel = "-100%",
                maxLabel = "+100%",
                onValueChange = { v -> editDebounced { it.copy(curveTension = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjOverlapRatio,
                description = strings.settingsDjOverlapRatioDesc,
                value = dj.overlapRatio,
                min = 0.30f,
                max = 1.00f,
                step = 0.05f,
                valueLabel = formatPercent(dj.overlapRatio),
                minLabel = "30%",
                maxLabel = "100%",
                onValueChange = { v -> editDebounced { it.copy(overlapRatio = v) } },
            )
        }

        // Section 3: 3-Band Isolator & Crossover (collapsed by default)
        DjCollapsibleSection(
            title = strings.settingsDjSectionIsolator,
            summary = "${dj.lowCrossHz}/${dj.highCrossHz} ${strings.settingsUnitHz} · ${formatPercent(dj.bassSwapPoint)}",
            initiallyExpanded = false,
        ) {
            DjIntSlider(
                title = strings.settingsDjLowCrossHz,
                description = strings.settingsDjLowCrossHzDesc,
                value = dj.lowCrossHz,
                min = 120,
                max = 450,
                step = 10,
                valueLabel = "${dj.lowCrossHz} ${strings.settingsUnitHz}",
                minLabel = "120 ${strings.settingsUnitHz}",
                maxLabel = "450 ${strings.settingsUnitHz}",
                onValueChange = { v -> editDebounced { it.copy(lowCrossHz = v) } },
            )

            DjIntSlider(
                title = strings.settingsDjHighCrossHz,
                description = strings.settingsDjHighCrossHzDesc,
                value = dj.highCrossHz,
                min = 2000,
                max = 6000,
                step = 100,
                valueLabel = "${dj.highCrossHz} ${strings.settingsUnitHz}",
                minLabel = "2000 ${strings.settingsUnitHz}",
                maxLabel = "6000 ${strings.settingsUnitHz}",
                onValueChange = { v -> editDebounced { it.copy(highCrossHz = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjBassSwapPoint,
                description = strings.settingsDjBassSwapPointDesc,
                value = dj.bassSwapPoint,
                min = 0.15f,
                max = 0.85f,
                step = 0.01f,
                valueLabel = formatPercent(dj.bassSwapPoint),
                minLabel = "15%",
                maxLabel = "85%",
                onValueChange = { v -> editDebounced { it.copy(bassSwapPoint = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjBassSwapWidth,
                description = strings.settingsDjBassSwapWidthDesc,
                value = dj.bassSwapWidth,
                min = 0.02f,
                max = 0.40f,
                step = 0.02f,
                valueLabel = formatPercent(dj.bassSwapWidth),
                minLabel = "2%",
                maxLabel = "40%",
                onValueChange = { v -> editDebounced { it.copy(bassSwapWidth = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjBassKillDb,
                description = strings.settingsDjBassKillDbDesc,
                value = dj.bassKillDb,
                min = -60f,
                max = -6f,
                step = 2f,
                valueLabel = formatBassKillDb(dj.bassKillDb, strings),
                minLabel = strings.settingsDjBassFullKill,
                maxLabel = "-6 ${strings.settingsUnitDb}",
                onValueChange = { v -> editDebounced { it.copy(bassKillDb = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjMidDuckDepth,
                description = strings.settingsDjMidDuckDepthDesc,
                value = dj.midDuckDepth,
                min = 0f,
                max = 0.70f,
                step = 0.05f,
                valueLabel = formatPercent(dj.midDuckDepth),
                minLabel = "0%",
                maxLabel = "70%",
                onValueChange = { v -> editDebounced { it.copy(midDuckDepth = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjHighBlend,
                description = strings.settingsDjHighBlendDesc,
                value = dj.highBlend,
                min = 0f,
                max = 1.00f,
                step = 0.05f,
                valueLabel = formatPercent(dj.highBlend),
                minLabel = "0%",
                maxLabel = "100%",
                onValueChange = { v -> editDebounced { it.copy(highBlend = v) } },
            )

            SettingItemRow(
                title = strings.settingsDjFilterOrder24Db,
                description = strings.settingsDjFilterOrder24DbDesc,
                toggle = true,
                checked = dj.filterOrder24Db,
                onClick = { editImmediate { it.copy(filterOrder24Db = !it.filterOrder24Db) } },
            )
        }

        // Section 4: Color FX, Echo & Turntable (collapsed by default)
        DjCollapsibleSection(
            title = strings.settingsDjSectionColorFx,
            summary = "${strings.djColorFilterTypeLabel(dj.filterType)} · Q ${formatOneDecimal(dj.filterResonanceQ)}",
            initiallyExpanded = false,
        ) {
            SettingChipRow(
                title = strings.settingsDjFilterType,
                options = DjColorFilterType.entries.map(strings::djColorFilterTypeLabel),
                selectedIndex = DjColorFilterType.entries.indexOf(dj.filterType).coerceAtLeast(0),
                onSelect = { idx ->
                    DjColorFilterType.entries.getOrNull(idx)?.let { type ->
                        editImmediate { it.copy(filterType = type) }
                    }
                },
            )

            DjFloatSlider(
                title = strings.settingsDjFilterResonanceQ,
                description = strings.settingsDjFilterResonanceQDesc,
                value = dj.filterResonanceQ,
                min = 0.5f,
                max = 5.0f,
                step = 0.1f,
                valueLabel = "Q ${formatOneDecimal(dj.filterResonanceQ)}",
                minLabel = "Q 0.5",
                maxLabel = "Q 5.0",
                onValueChange = { v -> editDebounced { it.copy(filterResonanceQ = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjFilterSweepDepth,
                description = strings.settingsDjFilterSweepDepthDesc,
                value = dj.filterSweepDepth,
                min = 0f,
                max = 1.0f,
                step = 0.05f,
                valueLabel = formatPercent(dj.filterSweepDepth),
                minLabel = "0%",
                maxLabel = "100%",
                onValueChange = { v -> editDebounced { it.copy(filterSweepDepth = v) } },
            )

            SettingItemRow(
                title = strings.settingsDjEchoTailEnabled,
                description = strings.settingsDjEchoTailEnabledDesc,
                toggle = true,
                checked = dj.echoTailEnabled,
                onClick = { editImmediate { it.copy(echoTailEnabled = !it.echoTailEnabled) } },
            )

            DjIntSlider(
                title = strings.settingsDjEchoDelayMs,
                description = strings.settingsDjEchoDelayMsDesc,
                value = dj.echoDelayMs,
                min = 120,
                max = 600,
                step = 10,
                valueLabel = "${dj.echoDelayMs} ${strings.settingsUnitMs}",
                minLabel = "120 ${strings.settingsUnitMs}",
                maxLabel = "600 ${strings.settingsUnitMs}",
                onValueChange = { v -> editDebounced { it.copy(echoDelayMs = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjEchoFeedback,
                description = strings.settingsDjEchoFeedbackDesc,
                value = dj.echoFeedback,
                min = 0.10f,
                max = 0.75f,
                step = 0.05f,
                valueLabel = formatPercent(dj.echoFeedback),
                minLabel = "10%",
                maxLabel = "75%",
                onValueChange = { v -> editDebounced { it.copy(echoFeedback = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjEchoWetMix,
                description = strings.settingsDjEchoWetMixDesc,
                value = dj.echoWetMix,
                min = 0.10f,
                max = 0.85f,
                step = 0.05f,
                valueLabel = formatPercent(dj.echoWetMix),
                minLabel = "10%",
                maxLabel = "85%",
                onValueChange = { v -> editDebounced { it.copy(echoWetMix = v) } },
            )

            DjFloatSlider(
                title = strings.settingsDjVinylBrakeDepth,
                description = strings.settingsDjVinylBrakeDepthDesc,
                value = dj.vinylBrakeDepth,
                min = 0f,
                max = 1.0f,
                step = 0.05f,
                valueLabel = formatPercent(dj.vinylBrakeDepth),
                minLabel = "0%",
                maxLabel = "100%",
                onValueChange = { v -> editDebounced { it.copy(vinylBrakeDepth = v) } },
            )
        }

        // Section 5: Tempo, Beat & Mastering (collapsed by default)
        DjCollapsibleSection(
            title = strings.settingsDjSectionTempoMastering,
            summary = "${strings.djTempoSyncModeLabel(dj.tempoSyncMode)} · ${strings.djLimiterModeLabel(dj.limiterMode)}",
            initiallyExpanded = false,
        ) {
            SettingItemRow(
                title = strings.settingsDjBeatQuantizeSwap,
                description = strings.settingsDjBeatQuantizeSwapDesc,
                toggle = true,
                checked = dj.beatQuantizeSwap,
                onClick = { editImmediate { it.copy(beatQuantizeSwap = !it.beatQuantizeSwap) } },
            )

            SettingChipRow(
                title = strings.settingsDjTempoSyncMode,
                options = DjTempoSyncMode.entries.map(strings::djTempoSyncModeLabel),
                selectedIndex = DjTempoSyncMode.entries.indexOf(dj.tempoSyncMode).coerceAtLeast(0),
                onSelect = { idx ->
                    DjTempoSyncMode.entries.getOrNull(idx)?.let { mode ->
                        editImmediate { it.copy(tempoSyncMode = mode) }
                    }
                },
            )

            DjFloatSlider(
                title = strings.settingsDjMaxPitchShiftPct,
                description = strings.settingsDjMaxPitchShiftPctDesc,
                value = dj.maxPitchShiftPct,
                min = 2f,
                max = 12f,
                step = 0.5f,
                valueLabel = formatPitchShiftPct(dj.maxPitchShiftPct),
                minLabel = "±2%",
                maxLabel = "±12%",
                onValueChange = { v -> editDebounced { it.copy(maxPitchShiftPct = v) } },
            )

            SettingItemRow(
                title = strings.settingsDjKeyLock,
                description = strings.settingsDjKeyLockDesc,
                toggle = true,
                checked = dj.keyLock,
                onClick = { editImmediate { it.copy(keyLock = !it.keyLock) } },
            )

            SettingItemRow(
                title = strings.settingsDjAutoGainMatch,
                description = strings.settingsDjAutoGainMatchDesc,
                toggle = true,
                checked = dj.autoGainMatch,
                onClick = { editImmediate { it.copy(autoGainMatch = !it.autoGainMatch) } },
            )

            SettingChipRow(
                title = strings.settingsDjLimiterMode,
                options = DjLimiterMode.entries.map(strings::djLimiterModeLabel),
                selectedIndex = DjLimiterMode.entries.indexOf(dj.limiterMode).coerceAtLeast(0),
                onSelect = { idx ->
                    DjLimiterMode.entries.getOrNull(idx)?.let { mode ->
                        editImmediate { it.copy(limiterMode = mode) }
                    }
                },
            )

            DjFloatSlider(
                title = strings.settingsDjLimiterCeilingDb,
                description = strings.settingsDjLimiterCeilingDbDesc,
                value = dj.limiterCeilingDb,
                min = -3.0f,
                max = 0.0f,
                step = 0.1f,
                valueLabel = "${formatOneDecimal(dj.limiterCeilingDb)} ${strings.settingsUnitDb}",
                minLabel = "-3.0 ${strings.settingsUnitDb}",
                maxLabel = "0.0 ${strings.settingsUnitDb}",
                onValueChange = { v -> editDebounced { it.copy(limiterCeilingDb = v) } },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DjTransitionVisualizer(dj: DjMixSettings) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val isDark = YaWaveTheme.isDark
    val containerShape = RoundedCornerShape(16.dp)
    val surfaceBg = if (isDark) Color(0xFF0E0E13) else Color(0xFFF5F6FA)
    val gridColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
    val playheadColor = colors.controlsColorPrimaryDefaultEnabled

    val sampleOutgoingBpm = if (dj.tempoSyncMode != DjTempoSyncMode.Off) 124f else null
    val sampleIncomingBpm = if (dj.tempoSyncMode != DjTempoSyncMode.Off) 128f else null
    val samples = remember(dj) {
        List(65) { i ->
            DjMixEvaluator.evaluate(
                settings = dj,
                progress = i / 64f,
                outgoingBpm = sampleOutgoingBpm,
                incomingBpm = sampleIncomingBpm,
            )
        }
    }
    val hasEcho = remember(samples) { samples.any { it.outgoing.echoWet > 0.001f } }
    val hasFilter = remember(samples) {
        dj.filterType != DjColorFilterType.Off &&
            samples.any {
                it.outgoing.filterMode != DjDeckFilterMode.Bypass ||
                    it.incoming.filterMode != DjDeckFilterMode.Bypass
            }
    }

    val previewProgressState = remember { mutableFloatStateOf(0.50f) }
    var isPreviewPlaying by remember { mutableStateOf(false) }

    LaunchedEffect(isPreviewPlaying, dj.durationSec) {
        if (!isPreviewPlaying) return@LaunchedEffect
        val previewDurationMs = (minOf(dj.durationSec, 6f) * 1000f).coerceAtLeast(1000f)
        var lastNanos = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dtMs = ((now - lastNanos) / 1_000_000f).coerceIn(0f, 100f)
            lastNanos = now
            val next = previewProgressState.floatValue + dtMs / previewDurationMs
            previewProgressState.floatValue = if (next >= 1f) 0f else next
        }
    }

    val density = LocalDensity.current
    val dashedEffect = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) }
    }
    val swapDash = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) }
    }
    val pathCache = remember { DjVisualizerPathCache() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(surfaceBg)
            .border(1.dp, colors.outlineColorPrimaryDisabled, containerShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.settingsDjVisualizerTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )

            YaPillButton(
                text = if (isPreviewPlaying) strings.settingsDjPreviewStop else strings.settingsDjPreviewPlay,
                icon = if (isPreviewPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                primary = isPreviewPlaying,
                height = 30.dp,
                onClick = {
                    if (!isPreviewPlaying && previewProgressState.floatValue >= 0.98f) {
                        previewProgressState.floatValue = 0f
                    }
                    isPreviewPlaying = !isPreviewPlaying
                },
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (isDark) Color(0xFF07070A) else Color(0xFFFFFFFF))
                .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(12.dp)),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            isPreviewPlaying = false
                            previewProgressState.floatValue =
                                (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isPreviewPlaying = false
                                previewProgressState.floatValue =
                                    (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                previewProgressState.floatValue =
                                    (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            },
                        )
                    },
            ) {
                val w = size.width
                val h = size.height
                if (w <= 1f || h <= 1f) return@Canvas

                val padTop = 10.dp.toPx()
                val padBottom = 10.dp.toPx()
                val plotH = (h - padTop - padBottom).coerceAtLeast(1f)
                val gridStroke = 1.dp.toPx()

                fun yForUnit(u: Float): Float = padTop + plotH * (1f - u.coerceIn(0f, 1f))

                // 25%, 50%, 75% grid lines
                for (q in 1..3) {
                    val frac = q * 0.25f
                    val gy = yForUnit(frac)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, gy),
                        end = Offset(w, gy),
                        strokeWidth = gridStroke,
                    )
                    val gx = w * frac
                    drawLine(
                        color = gridColor,
                        start = Offset(gx, 0f),
                        end = Offset(gx, h),
                        strokeWidth = gridStroke,
                    )
                }

                // Bass Swap shaded window
                val swapCenter = samples[0].effectiveSwapPoint.coerceIn(0f, 1f)
                val halfSwap = (dj.bassSwapWidth * 0.5f).coerceAtLeast(0.01f)
                val swapLeftX = w * (swapCenter - halfSwap).coerceIn(0f, 1f)
                val swapRightX = w * (swapCenter + halfSwap).coerceIn(0f, 1f)
                drawRect(
                    color = playheadColor.copy(alpha = if (isDark) 0.14f else 0.10f),
                    topLeft = Offset(swapLeftX, 0f),
                    size = Size((swapRightX - swapLeftX).coerceAtLeast(2f), h),
                )
                drawLine(
                    color = playheadColor.copy(alpha = 0.45f),
                    start = Offset(w * swapCenter, 0f),
                    end = Offset(w * swapCenter, h),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = swapDash,
                )

                pathCache.ensureBuilt(samples, w, h, padTop, plotH)

                if (hasEcho) {
                    drawPath(
                        path = pathCache.echoFillPath,
                        color = ColorEchoWash.copy(alpha = 0.22f),
                    )
                    drawPath(
                        path = pathCache.echoStrokePath,
                        color = ColorEchoWash.copy(alpha = 0.85f),
                        style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                if (hasFilter) {
                    if (pathCache.outFilterStarted) {
                        drawPath(
                            path = pathCache.outFilterPath,
                            color = ColorFilterSweep.copy(alpha = 0.90f),
                            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                    if (pathCache.inFilterStarted) {
                        drawPath(
                            path = pathCache.inFilterPath,
                            color = ColorFilterSweep.copy(alpha = 0.65f),
                            style = Stroke(
                                width = 1.6.dp.toPx(),
                                pathEffect = dashedEffect,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }

                // Bass dashed curves
                drawPath(
                    path = pathCache.outBassPath,
                    color = ColorOutBass,
                    style = Stroke(
                        width = 1.8.dp.toPx(),
                        pathEffect = dashedEffect,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
                drawPath(
                    path = pathCache.inBassPath,
                    color = ColorInBass,
                    style = Stroke(
                        width = 1.8.dp.toPx(),
                        pathEffect = dashedEffect,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )

                // Main Volume curves
                drawPath(
                    path = pathCache.outVolPath,
                    color = ColorOutVol,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    path = pathCache.inVolPath,
                    color = ColorInVol,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Interactive playhead
                val playX = (w * previewProgressState.floatValue.coerceIn(0f, 1f)).coerceIn(2f, w - 2f)
                drawLine(
                    color = playheadColor,
                    start = Offset(playX, 0f),
                    end = Offset(playX, h),
                    strokeWidth = 2.dp.toPx(),
                )
                drawCircle(
                    color = playheadColor,
                    radius = 4.dp.toPx(),
                    center = Offset(playX, padTop * 0.6f),
                )
                drawCircle(
                    color = Color.White,
                    radius = 2.dp.toPx(),
                    center = Offset(playX, padTop * 0.6f),
                )
            }
        }

        // Compact legend row
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DjLegendItem(ColorOutVol, strings.settingsDjLegendOutVol, dashed = false)
            DjLegendItem(ColorOutBass, strings.settingsDjLegendOutBass, dashed = true)
            DjLegendItem(ColorInVol, strings.settingsDjLegendInVol, dashed = false)
            DjLegendItem(ColorInBass, strings.settingsDjLegendInBass, dashed = true)
            if (hasFilter) {
                DjLegendItem(ColorFilterSweep, strings.settingsDjLegendFilter, dashed = false)
            }
            if (hasEcho) {
                DjLegendItem(ColorEchoWash, strings.settingsDjLegendEcho, dashed = false)
            }
            DjLegendZoneItem(playheadColor.copy(alpha = 0.45f), strings.settingsDjLegendSwapZone)
        }

        // Live readout at playhead (isolated composable so 60-120fps preview only recomposes this readout)
        DjVisualizerPlayheadReadout(
            samples = samples,
            progressProvider = { previewProgressState.floatValue },
        )
    }
}

private class DjVisualizerPathCache {
    var samples: List<DjTransitionPair>? = null
    var width: Float = -1f
    var height: Float = -1f
    var padTop: Float = -1f
    var plotH: Float = -1f
    var outFilterStarted: Boolean = false
    var inFilterStarted: Boolean = false
    val outVolPath = Path()
    val outBassPath = Path()
    val echoFillPath = Path()
    val echoStrokePath = Path()
    val inVolPath = Path()
    val inBassPath = Path()
    val outFilterPath = Path()
    val inFilterPath = Path()

    fun ensureBuilt(
        samples: List<DjTransitionPair>,
        w: Float,
        h: Float,
        padTop: Float,
        plotH: Float,
    ) {
        if (this.samples === samples &&
            this.width == w &&
            this.height == h &&
            this.padTop == padTop &&
            this.plotH == plotH
        ) {
            return
        }
        this.samples = samples
        this.width = w
        this.height = h
        this.padTop = padTop
        this.plotH = plotH

        fun yForUnit(u: Float): Float = padTop + plotH * (1f - u.coerceIn(0f, 1f))

        outVolPath.reset()
        outBassPath.reset()
        echoFillPath.reset()
        echoStrokePath.reset()
        inVolPath.reset()
        inBassPath.reset()
        outFilterPath.reset()
        inFilterPath.reset()

        outFilterStarted = false
        inFilterStarted = false

        samples.forEachIndexed { idx, pair ->
            val x = w * (idx / 64f)
            val oyVol = yForUnit(pair.outgoing.volume)
            val oyBass = yForUnit(pair.outgoing.volume * pair.outgoing.lowGain)
            val iyVol = yForUnit(pair.incoming.volume.coerceIn(0f, 1f))
            val iyBass = yForUnit((pair.incoming.volume * pair.incoming.lowGain).coerceIn(0f, 1f))
            val echoY = yForUnit(pair.outgoing.echoWet)

            if (idx == 0) {
                outVolPath.moveTo(x, oyVol)
                outBassPath.moveTo(x, oyBass)
                inVolPath.moveTo(x, iyVol)
                inBassPath.moveTo(x, iyBass)
                echoFillPath.moveTo(x, yForUnit(0f))
                echoFillPath.lineTo(x, echoY)
                echoStrokePath.moveTo(x, echoY)
            } else {
                outVolPath.lineTo(x, oyVol)
                outBassPath.lineTo(x, oyBass)
                inVolPath.lineTo(x, iyVol)
                inBassPath.lineTo(x, iyBass)
                echoFillPath.lineTo(x, echoY)
                echoStrokePath.lineTo(x, echoY)
            }

            if (pair.outgoing.filterMode != DjDeckFilterMode.Bypass) {
                val fy = yForUnit(freqToNorm(pair.outgoing.filterCutoffHz))
                if (!outFilterStarted) {
                    outFilterPath.moveTo(x, fy)
                    outFilterStarted = true
                } else {
                    outFilterPath.lineTo(x, fy)
                }
            }
            if (pair.incoming.filterMode != DjDeckFilterMode.Bypass) {
                val fy = yForUnit(freqToNorm(pair.incoming.filterCutoffHz))
                if (!inFilterStarted) {
                    inFilterPath.moveTo(x, fy)
                    inFilterStarted = true
                } else {
                    inFilterPath.lineTo(x, fy)
                }
            }
        }
        echoFillPath.lineTo(w, yForUnit(0f))
        echoFillPath.close()
    }
}

@Composable
private fun DjVisualizerPlayheadReadout(
    samples: List<DjTransitionPair>,
    progressProvider: () -> Float,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val progress = progressProvider().coerceIn(0f, 1f)
    val idx = (progress * 64f).roundToInt().coerceIn(0, 64)
    val playheadPair = samples[idx]
    val outFrame = playheadPair.outgoing
    val inFrame = playheadPair.incoming
    val filterReadout = when {
        outFrame.filterMode != DjDeckFilterMode.Bypass -> formatFilterCutoff(outFrame.filterCutoffHz, strings)
        inFrame.filterMode != DjDeckFilterMode.Bypass -> formatFilterCutoff(inFrame.filterCutoffHz, strings)
        else -> "—"
    }
    val displaySpeed = if (abs(outFrame.playbackRate - 1f) > 0.005f) {
        outFrame.playbackRate
    } else {
        inFrame.playbackRate
    }
    val readoutSummary = buildString {
        append("t=${(progress * 100f).roundToInt()}%")
        append(" · ${strings.settingsDjReadoutOut} ")
        append("${(outFrame.lowGain * 100f).roundToInt()}/")
        append("${(outFrame.midGain * 100f).roundToInt()}/")
        append("${(outFrame.highGain * 100f).roundToInt()}%")
        append(" · ${strings.settingsDjReadoutIn} ")
        append("${(inFrame.lowGain * 100f).roundToInt()}/")
        append("${(inFrame.midGain * 100f).roundToInt()}/")
        append("${(inFrame.highGain * 100f).roundToInt()}%")
        append(" · ${strings.settingsDjReadoutFilter} $filterReadout")
        append(" · ${strings.settingsDjReadoutSpeed} ${formatPlaybackSpeed(displaySpeed)}")
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.controlsColorSecondaryDefaultEnabled)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(
            text = readoutSummary,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun DjLegendItem(
    color: Color,
    label: String,
    dashed: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dashed) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.width(5.dp).height(2.dp).background(color, RoundedCornerShape(1.dp)))
                Box(Modifier.width(5.dp).height(2.dp).background(color, RoundedCornerShape(1.dp)))
            }
        } else {
            Box(Modifier.width(12.dp).height(2.5.dp).background(color, RoundedCornerShape(1.dp)))
        }
        Text(
            text = label,
            color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun DjLegendZoneItem(
    color: Color,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color),
        )
        Text(
            text = label,
            color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun DjCompactResetButton(
    label: String,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (hovered) colors.controlsColorSecondaryDefaultHovered
                else colors.controlsColorSecondaryDefaultEnabled,
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DjCollapsibleSection(
    title: String,
    summary: String,
    initiallyExpanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = YaWaveTheme.colors
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
    )
    val shape = RoundedCornerShape(16.dp)
    val cardBg = if (YaWaveTheme.isDark) {
        colors.surfaceColorPrimaryEnabledList
    } else {
        colors.backgroundColorPrimaryEnabledBasic
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardBg)
            .border(1.dp, colors.outlineColorPrimaryDisabled, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = { expanded = !expanded },
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = if (hovered) colors.controlsColorPrimaryTextHovered else colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (!expanded && summary.isNotEmpty()) {
                    Text(
                        text = summary,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            YaIcon(
                icon = YaIconId.ArrowDown,
                size = 18.dp,
                tint = colors.controlsColorPrimaryTextEnabled,
                modifier = Modifier.rotate(chevronRotation),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun DjFloatSlider(
    title: String,
    description: String,
    value: Float,
    min: Float,
    max: Float,
    step: Float,
    valueLabel: String,
    minLabel: String,
    maxLabel: String,
    onValueChange: (Float) -> Unit,
) {
    val clamped = value.coerceIn(min, max)
    val fraction = if (max > min) ((clamped - min) / (max - min)).coerceIn(0f, 1f) else 0f
    val currentValue by rememberUpdatedState(clamped)
    val currentOnChange by rememberUpdatedState(onValueChange)

    DjBaseSlider(
        title = title,
        description = description,
        valueLabel = valueLabel,
        minLabel = minLabel,
        maxLabel = maxLabel,
        fraction = fraction,
        onFractionPick = { frac ->
            val raw = min + frac * (max - min)
            val steps = ((raw - min) / step).roundToInt()
            val snapped = ((min + steps * step) * 1000f).roundToInt() / 1000f
            val finalValue = snapped.coerceIn(min, max)
            if (abs(finalValue - currentValue) > 1e-4f) {
                currentOnChange(finalValue)
            }
        },
    )
}

@Composable
private fun DjIntSlider(
    title: String,
    description: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    valueLabel: String,
    minLabel: String,
    maxLabel: String,
    onValueChange: (Int) -> Unit,
) {
    val clamped = value.coerceIn(min, max)
    val fraction = if (max > min) ((clamped - min).toFloat() / (max - min).toFloat()).coerceIn(0f, 1f) else 0f
    val currentValue by rememberUpdatedState(clamped)
    val currentOnChange by rememberUpdatedState(onValueChange)

    DjBaseSlider(
        title = title,
        description = description,
        valueLabel = valueLabel,
        minLabel = minLabel,
        maxLabel = maxLabel,
        fraction = fraction,
        onFractionPick = { frac ->
            val raw = min + frac * (max - min)
            val steps = ((raw - min) / step.toFloat()).roundToInt()
            val snapped = (min + steps * step).coerceIn(min, max)
            if (snapped != currentValue) {
                currentOnChange(snapped)
            }
        },
    )
}

@Composable
private fun DjBaseSlider(
    title: String,
    description: String,
    valueLabel: String,
    minLabel: String,
    maxLabel: String,
    fraction: Float,
    onFractionPick: (Float) -> Unit,
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current
    val thumbSizeDp = 16.dp
    val thumbPx = with(density) { thumbSizeDp.toPx() }
    val currentPick by rememberUpdatedState(onFractionPick)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (description.isNotEmpty()) {
                    Text(
                        text = description,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Text(
                text = valueLabel,
                color = colors.controlsColorPrimaryDefaultEnabled,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val trackWidthPx = with(density) { maxWidth.toPx() }
            val usablePx = (trackWidthPx - thumbPx).coerceAtLeast(1f)
            val currentUsablePx by rememberUpdatedState(usablePx)

            fun pickFromX(xPx: Float) {
                val frac = ((xPx - thumbPx / 2f) / currentUsablePx).coerceIn(0f, 1f)
                currentPick(frac)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(Unit) {
                        detectTapGestures { offset -> pickFromX(offset.x) }
                    }
                    .pointerInput(Unit) {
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
                        .background(colors.controlsColorPrimaryDefaultEnabled)
                        .border(2.dp, Color.White, CircleShape),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = minLabel,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = maxLabel,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

private fun freqToNorm(hz: Float): Float {
    val minLn = ln(20.0)
    val maxLn = ln(20_000.0)
    val clamped = hz.coerceIn(20f, 20_000f).toDouble()
    return ((ln(clamped) - minLn) / (maxLn - minLn)).toFloat().coerceIn(0f, 1f)
}

internal fun formatOneDecimal(value: Float): String {
    val tenths = (value * 10f).roundToInt()
    val neg = tenths < 0
    val absTenths = abs(tenths)
    val whole = absTenths / 10
    val frac = absTenths % 10
    return if (neg) "-$whole.$frac" else "$whole.$frac"
}

private fun formatDjSeconds(sec: Float, strings: AppStrings, alwaysDecimal: Boolean): String {
    val tenths = (sec * 10f).roundToInt()
    return if (!alwaysDecimal && tenths % 10 == 0) {
        "${tenths / 10} ${strings.settingsUnitSec}"
    } else {
        "${formatOneDecimal(sec)} ${strings.settingsUnitSec}"
    }
}

private fun formatPercent(fraction: Float): String = "${(fraction * 100f).roundToInt()}%"

private fun formatSignedPercent(fraction: Float): String {
    val pct = (fraction * 100f).roundToInt()
    return if (pct > 0) "+$pct%" else "$pct%"
}

private fun formatBassKillDb(db: Float, strings: AppStrings): String =
    if (db <= -58f) strings.settingsDjBassFullKill else "${db.roundToInt()} ${strings.settingsUnitDb}"

private fun formatFilterCutoff(hz: Float, strings: AppStrings): String =
    if (hz >= 1000f) "${formatOneDecimal(hz / 1000f)} ${strings.settingsUnitKHz}"
    else "${hz.roundToInt()} ${strings.settingsUnitHz}"

private fun formatPlaybackSpeed(rate: Float): String {
    val hundredths = (rate * 100f).roundToInt().coerceAtLeast(0)
    val whole = hundredths / 100
    val frac = (hundredths % 100).toString().padStart(2, '0')
    return "x$whole.$frac"
}

private fun formatPitchShiftPct(pct: Float): String {
    val tenths = (pct * 10f).roundToInt()
    return if (tenths % 10 == 0) "±${tenths / 10}%" else "±${formatOneDecimal(pct)}%"
}
