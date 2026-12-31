package com.yawave.app.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelState
import com.yawave.app.ai.PlatformOnnxRuntime
import com.yawave.app.lyrics.LyricsModelState
import com.yawave.app.lyrics.PlatformTinyAsrEngine
import com.yawave.app.ui.components.SettingsSliderTrack
import com.yawave.app.ui.components.YaAnchoredPopup
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaMobileBottomSheetOverlay
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaSwitch
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt

/**
 * Returns true if at least one on-device AI feature (ONNX Runtime or TinyASR) is supported on this platform.
 */
internal fun isPlayerAiSupported(): Boolean =
    PlatformOnnxRuntime.isRuntimeSupported || PlatformTinyAsrEngine.isRuntimeSupported

@Immutable
internal data class PlayerAiStatus(
    val hasActiveAi: Boolean = false,
    val isBusy: Boolean = false,
)

@Composable
internal fun rememberPlayerAiStatus(): PlayerAiStatus {
    val syncActions = LocalLyricsSyncActions.current
    val aiActions = LocalLyricsAiActions.current
    val syncModelState = syncActions?.modelStateFlow?.collectAsState()?.value
    val modelStates = aiActions?.aiModelStatesFlow?.collectAsState()?.value.orEmpty()

    val pausedByLightMode = aiActions?.aiDisabledByLightMode == true
    val anyAiModelDownloading = syncModelState is LyricsModelState.Downloading ||
        modelStates.values.any { it is AiModelState.Downloading }
    val hasActiveAi = !pausedByLightMode && aiActions?.karaokeActive == true
    val isBusy = !pausedByLightMode && (
        (syncActions?.aligning == true) ||
            (aiActions?.karaokeSeparating == true) ||
            anyAiModelDownloading
        )

    return PlayerAiStatus(hasActiveAi = hasActiveAi, isBusy = isBusy)
}

/**
 * Crisp 4-point sparkle + small accent star vector icon drawn directly with Compose Canvas.
 */
@Composable
fun PlayerAiSparkleIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        val cx = w * 0.44f
        val cy = h * 0.54f
        val r = w * 0.38f
        val inner = r * 0.24f

        val mainStar = Path().apply {
            moveTo(cx, cy - r)
            quadraticTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + r, cy)
            quadraticTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + r)
            quadraticTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - r, cy)
            quadraticTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - r)
            close()
        }
        drawPath(path = mainStar, color = tint)

        val sx = w * 0.78f
        val sy = h * 0.22f
        val sr = w * 0.16f
        val sInner = sr * 0.26f

        val accentStar = Path().apply {
            moveTo(sx, sy - sr)
            quadraticTo(sx + sInner * 0.35f, sy - sInner * 0.35f, sx + sr, sy)
            quadraticTo(sx + sInner * 0.35f, sy + sInner * 0.35f, sx, sy + sr)
            quadraticTo(sx - sInner * 0.35f, sy + sInner * 0.35f, sx - sr, sy)
            quadraticTo(sx - sInner * 0.35f, sy - sInner * 0.35f, sx, sy - sr)
            close()
        }
        drawPath(path = accentStar, color = tint.copy(alpha = tint.alpha * 0.85f))
    }
}

/**
 * Shared icon + active/busy indicator overlay for any player AI trigger button (V1/V2 Desktop & Mobile).
 */
@Composable
internal fun BoxScope.PlayerAiButtonGlyph(
    status: PlayerAiStatus,
    tint: Color,
    accentColor: Color,
    expanded: Boolean = false,
    iconSize: Dp = 18.dp,
    badgePadding: Dp = 7.dp,
) {
    if (status.isBusy) {
        YaSpinner(
            size = iconSize,
            strokeWidth = 2.dp,
            color = accentColor,
            trackColor = tint.copy(alpha = 0.22f),
        )
    } else {
        PlayerAiSparkleIcon(
            tint = if (expanded || status.hasActiveAi) accentColor else tint,
            size = iconSize,
        )
        if (status.hasActiveAi) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = badgePadding, end = badgePadding)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
        }
    }
}

/**
 * Borderless, backdrop-free circular AI trigger button for classic V1 Desktop player.
 */
@Composable
internal fun PlayerAiTriggerButton(
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    inkColor: Color = Color.White,
) {
    val status = rememberPlayerAiStatus()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val iconTint by animateColorAsState(
        targetValue = when {
            expanded || status.hasActiveAi -> accentColor
            hovered -> inkColor
            else -> inkColor.copy(alpha = 0.82f)
        },
        animationSpec = tween(durationMillis = 140),
        label = "playerAiTriggerTint",
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        PlayerAiButtonGlyph(
            status = status,
            tint = iconTint,
            accentColor = accentColor,
            expanded = expanded,
            iconSize = iconSize,
            badgePadding = 9.dp,
        )
    }
}

/**
 * Native YaWave-styled AI features menu content shared across Desktop popup and Mobile bottom sheet,
 * matching [YnisonDevicesContent] surface tokens, typography, row styling, switches, and footer link.
 */
@Composable
internal fun PlayerAiFeaturesMenuContent(
    onDismiss: () -> Unit,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    modifier: Modifier = Modifier,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedDarkFlag = isDarkSurface
    @Suppress("UNUSED_VARIABLE")
    val unusedAccentFlag = accentColor

    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val accent = colors.controlsColorPrimaryDefaultEnabled
    val syncActions = LocalLyricsSyncActions.current
    val aiActions = LocalLyricsAiActions.current
    val syncModelState = syncActions?.modelStateFlow?.collectAsState()?.value
    val modelStates = aiActions?.aiModelStatesFlow?.collectAsState()?.value.orEmpty()

    val showSyncSection = syncActions != null &&
        PlatformTinyAsrEngine.isRuntimeSupported &&
        syncModelState != null &&
        syncModelState !is LyricsModelState.Unsupported

    val showManualSyncAction = showSyncSection &&
        aiActions?.hasLyrics == true &&
        !aiActions.hasSyncedLyrics

    val showOnnxRows = aiActions != null &&
        PlatformOnnxRuntime.isRuntimeSupported

    val pausedByLightMode = aiActions?.aiDisabledByLightMode == true
    val trackKey = aiActions?.currentTrackKey?.takeIf { it.isNotBlank() }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header — matches YnisonDevicesContent header typography
        Text(
            text = strings.playerAiMenuTitle,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (pausedByLightMode) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.controlsColorSecondaryDefaultEnabled)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = strings.aiPausedByLightModeNotice,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 1. Auto-sync lyrics toggle + manual sync / progress row
            if (showSyncSection) {
                if (aiActions != null) {
                    AiMenuToggleRow(
                        title = strings.lyricsAutoSyncTitle,
                        subtitle = null,
                        checked = aiActions.autoSyncLyrics,
                        enabled = !pausedByLightMode,
                        isError = false,
                        onToggle = { aiActions.onSetAutoSyncLyrics(!aiActions.autoSyncLyrics) },
                    )
                }

                if (!pausedByLightMode) {
                    when {
                        syncModelState is LyricsModelState.Downloading -> {
                            val pct = (syncModelState.progress * 100f).toInt().coerceIn(0, 99)
                            AiMenuDownloadRow(
                                label = strings.lyricsSyncDownloading(pct),
                                cancelLabel = strings.lyricsSyncModelCancel,
                                progress = syncModelState.progress,
                                onCancel = syncActions.onCancelModelDownload,
                            )
                        }

                        syncActions.aligning -> {
                            val pct = (syncActions.progress * 100f).toInt().coerceIn(0, 99)
                            AiMenuBusyRow(
                                label = strings.lyricsSyncInProgress(pct),
                            )
                        }

                        showManualSyncAction -> {
                            val isError = syncActions.error != null
                            val title = when {
                                isError -> strings.lyricsSyncFailed
                                syncModelState is LyricsModelState.Ready -> strings.lyricsSyncButton
                                else -> strings.lyricsSyncButtonWithSize
                            }
                            val subtitle = if (isError) strings.lyricsSyncRetry else null
                            AiMenuActionRow(
                                title = title,
                                subtitle = subtitle,
                                isError = isError,
                                onClick = syncActions.onSyncTrack,
                            )
                        }
                    }
                }
            }

            // 2. AI DJ Mix toggle + download progress
            if (showOnnxRows) {
                val djModelState = modelStates[AiModelId.DjMixAi]
                AiMenuToggleRow(
                    title = strings.aiDjEnableTitle,
                    subtitle = trackKey?.let { strings.playerAiDjKeyLabel(it) },
                    checked = aiActions.djAiAnalysisEnabled,
                    enabled = !pausedByLightMode,
                    isError = false,
                    onToggle = { aiActions.onSetDjAiAnalysisEnabled(!aiActions.djAiAnalysisEnabled) },
                )
                if (!pausedByLightMode && djModelState is AiModelState.Downloading) {
                    val pct = (djModelState.progress * 100f).toInt().coerceIn(0, 99)
                    AiMenuDownloadRow(
                        label = strings.aiModelDownloading(pct),
                        cancelLabel = strings.aiModelCancel,
                        progress = djModelState.progress,
                        onCancel = { aiActions.onCancelModelDownload(AiModelId.DjMixAi) },
                    )
                }
            }

            // 3. Global persistent Karaoke toggle + download/separation progress + global Vocal Level slider
            if (showOnnxRows) {
                val karaokeModelState = modelStates[AiModelId.Karaoke]
                val active = aiActions.karaokeActive
                val isError = aiActions.karaokeError != null && !active
                AiMenuToggleRow(
                    title = strings.karaokeButton,
                    subtitle = when {
                        pausedByLightMode -> null
                        isError -> strings.karaokeFailed
                        active && !aiActions.karaokeSeparating && karaokeModelState !is AiModelState.Downloading ->
                            strings.karaokeActiveLabel
                        else -> null
                    },
                    checked = active,
                    enabled = !pausedByLightMode,
                    isError = isError && !pausedByLightMode,
                    onToggle = aiActions.onToggleKaraoke,
                )

                if (!pausedByLightMode) {
                    when {
                        karaokeModelState is AiModelState.Downloading -> {
                            val pct = (karaokeModelState.progress * 100f).toInt().coerceIn(0, 99)
                            AiMenuDownloadRow(
                                label = strings.aiModelDownloading(pct),
                                cancelLabel = strings.aiModelCancel,
                                progress = karaokeModelState.progress,
                                onCancel = { aiActions.onCancelModelDownload(AiModelId.Karaoke) },
                            )
                        }

                        aiActions.karaokeSeparating -> {
                            val pct = (aiActions.karaokeProgress * 100f).toInt().coerceIn(0, 99)
                            AiMenuBusyRow(
                                label = strings.karaokeSeparating(pct),
                                cancelLabel = strings.aiModelCancel,
                                onCancel = aiActions.onCancelKaraokeSeparation,
                            )
                        }
                    }

                    if (aiActions.karaokeActive) {
                        val vocalLevel = aiActions.karaokeVocalLevel.coerceIn(0f, 1f)
                        val pct = (vocalLevel * 100f).roundToInt()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.controlsColorSecondaryDefaultEnabled.copy(alpha = 0.5f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = strings.karaokeVocalLevelLabel(pct),
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            SettingsSliderTrack(
                                fraction = vocalLevel,
                                onFractionChange = aiActions.onSetKaraokeVocalLevel,
                                modifier = Modifier.fillMaxWidth(),
                                pointerInputKey = "player_ai_menu_karaoke_vocal_level",
                                fillThumb = false,
                            )
                        }
                    }
                }
            }
        }

        if (aiActions != null) {
            YaDivider(color = colors.outlineColorPrimaryDisabled)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                val settingsLinkInteraction = remember { MutableInteractionSource() }
                val settingsLinkHovered by settingsLinkInteraction.collectIsHoveredAsState()
                Text(
                    text = strings.playerAiOpenSettings,
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (settingsLinkHovered) {
                                colors.controlsColorSecondaryDefaultHovered
                            } else {
                                Color.Transparent
                            },
                        )
                        .hoverable(settingsLinkInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = settingsLinkInteraction,
                            indication = null,
                        ) {
                            onDismiss()
                            aiActions.onOpenAiSettings()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AiMenuActionRow(
    title: String,
    subtitle: String? = null,
    isError: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgColor = if (hovered) {
        colors.controlsColorSecondaryDefaultHovered
    } else {
        colors.controlsColorSecondaryDefaultEnabled
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor, shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = if (isError) {
                    colors.messageColorErrorTextEnabled
                } else {
                    colors.controlsColorPrimaryTextEnabledVariant
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AiMenuToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    isError: Boolean,
    onToggle: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgColor = if (hovered && enabled) {
        colors.controlsColorSecondaryDefaultHovered
    } else {
        colors.controlsColorSecondaryDefaultEnabled
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor, shape)
            .hoverable(interaction, enabled = enabled)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onToggle,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = when {
                    !enabled -> colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.55f)
                    checked -> colors.controlsColorPrimaryDefaultEnabled
                    else -> colors.controlsColorPrimaryTextEnabledVariant
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = if (isError) {
                        colors.messageColorErrorTextEnabled
                    } else {
                        colors.controlsColorPrimaryTextEnabled.copy(alpha = if (enabled) 1f else 0.55f)
                    },
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        YaSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = { if (enabled) onToggle() },
        )
    }
}

@Composable
private fun AiMenuBusyRow(
    label: String,
    cancelLabel: String? = null,
    onCancel: (() -> Unit)? = null,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.controlsColorSecondaryDefaultEnabled, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            YaSpinner(
                size = 14.dp,
                strokeWidth = 2.dp,
                color = colors.controlsColorPrimaryDefaultEnabled,
                trackColor = colors.outlineColorPrimaryDisabled,
            )
            Text(
                text = label,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (cancelLabel != null && onCancel != null) {
            Text(
                text = cancelLabel,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun AiMenuDownloadRow(
    label: String,
    cancelLabel: String,
    progress: Float,
    onCancel: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.controlsColorSecondaryDefaultEnabled, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = cancelLabel,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        val clampedProgress = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(CircleShape)
                .background(colors.outlineColorPrimaryDisabled),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(clampedProgress)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled),
            )
        }
    }
}

/**
 * Anchored native popover for Desktop fullscreen players (V1 & V2), matching [YnisonDevicesPopup].
 */
@Composable
internal fun PlayerAiDesktopPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    preferAbove: Boolean = false,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(16.dp)

    YaAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        preferAbove = preferAbove,
        horizontalAlignment = Alignment.End,
        gap = 8.dp,
        focusable = true,
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 280.dp, max = 330.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.45f),
                    spotColor = Color.Black.copy(alpha = 0.55f),
                )
                .clip(shape)
                .background(colors.backgroundColorPrimaryEnabledPopover, shape)
                .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
                .padding(16.dp),
        ) {
            PlayerAiFeaturesMenuContent(
                onDismiss = onDismissRequest,
                isDarkSurface = isDarkSurface,
                accentColor = accentColor,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Self-contained Desktop AI button + anchored native popover (used directly in V1 Desktop).
 */
@Composable
internal fun PlayerAiDesktopButton(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    inkColor: Color = Color.White,
    preferAbove: Boolean = false,
) {
    if (!isPlayerAiSupported()) return
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        PlayerAiTriggerButton(
            expanded = expanded,
            onClick = { expanded = !expanded },
            size = size,
            iconSize = iconSize,
            accentColor = accentColor,
            inkColor = inkColor,
        )
        PlayerAiDesktopPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            isDarkSurface = isDarkSurface,
            accentColor = accentColor,
            preferAbove = preferAbove,
        )
    }
}

/**
 * Native bottom sheet overlay matching [YnisonDevicesBottomSheet] for Mobile fullscreen players (V1 & V2).
 */
@Composable
internal fun PlayerAiMobileSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
) {
    val colors = YaWaveTheme.colors
    YaMobileBottomSheetOverlay(
        expanded = visible,
        onDismissRequest = onDismiss,
        backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
    ) {
        PlayerAiFeaturesMenuContent(
            onDismiss = onDismiss,
            isDarkSurface = isDarkSurface,
            accentColor = accentColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}
