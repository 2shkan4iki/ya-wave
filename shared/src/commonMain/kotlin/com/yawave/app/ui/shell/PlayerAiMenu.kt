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
import androidx.compose.foundation.layout.Spacer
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
import com.yawave.app.ui.components.YaMobileBottomSheetOverlay
import com.yawave.app.ui.components.YaSpinner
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

    val anyAiModelDownloading = syncModelState is LyricsModelState.Downloading ||
        modelStates.values.any { it is AiModelState.Downloading }
    val hasActiveAi = aiActions != null && (
        aiActions.karaokeActive ||
            aiActions.translationVisible ||
            aiActions.lyricsVisibleLines.isNotEmpty()
        )
    val isBusy = (syncActions?.aligning == true) ||
        (aiActions?.translating == true) ||
        (aiActions?.translatingSingleLine != null) ||
        (aiActions?.karaokeSeparating == true) ||
        anyAiModelDownloading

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

        // Main 4-point sparkle centered slightly bottom-left to balance the accent star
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

        // Small accent 4-point star in top-right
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
            tint = if (status.hasActiveAi) accentColor else tint,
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
 * Circular frosted-glass AI trigger button for classic V1 Desktop player (48.dp default).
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
    val bg by animateColorAsState(
        targetValue = when {
            hovered || expanded -> inkColor.copy(alpha = 0.18f)
            status.hasActiveAi || status.isBusy -> accentColor.copy(alpha = 0.16f)
            else -> inkColor.copy(alpha = 0.08f)
        },
        animationSpec = tween(durationMillis = 140),
        label = "playerAiTriggerBg",
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg, CircleShape)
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
            tint = inkColor,
            accentColor = accentColor,
            iconSize = iconSize,
            badgePadding = 9.dp,
        )
    }
}

/**
 * Unified frosted-glass AI features menu content shared across Desktop popup and Mobile bottom sheet.
 * Consolidates Lyrics Sync, Lyrics Translation, Karaoke + Vocal Level slider, AI DJ Key badge,
 * and a direct link to AI Settings.
 */
@Composable
internal fun PlayerAiFeaturesMenuContent(
    onDismiss: () -> Unit,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val syncActions = LocalLyricsSyncActions.current
    val aiActions = LocalLyricsAiActions.current
    val syncModelState = syncActions?.modelStateFlow?.collectAsState()?.value
    val modelStates = aiActions?.aiModelStatesFlow?.collectAsState()?.value.orEmpty()

    val inkColor = if (isDarkSurface) Color.White else Color(0xFF141416)
    val mutedInk = inkColor.copy(alpha = 0.62f)
    val dividerColor = inkColor.copy(alpha = 0.09f)

    val showSyncRow = aiActions?.hasLyrics == true &&
        !aiActions.hasSyncedLyrics &&
        syncActions != null &&
        PlatformTinyAsrEngine.isRuntimeSupported &&
        syncModelState != null &&
        syncModelState !is LyricsModelState.Unsupported

    val showTranslateRow = aiActions != null &&
        aiActions.hasLyrics &&
        PlatformOnnxRuntime.isRuntimeSupported

    val showKaraokeRow = aiActions != null &&
        PlatformOnnxRuntime.isRuntimeSupported

    val trackKey = aiActions?.currentTrackKey?.takeIf { it.isNotBlank() }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header: Title + AI Settings link
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                PlayerAiSparkleIcon(
                    tint = accentColor,
                    size = 17.dp,
                )
                Text(
                    text = strings.playerAiMenuTitle,
                    color = inkColor.copy(alpha = 0.96f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (aiActions != null) {
                Text(
                    text = strings.playerAiOpenSettings,
                    color = accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            onDismiss()
                            aiActions.onOpenAiSettings()
                        }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerColor),
        )

        // 1. Lyrics Sync row (unsynced lyrics + TinyASR supported)
        if (showSyncRow) {
            when {
                syncModelState is LyricsModelState.Downloading -> {
                    val pct = (syncModelState.progress * 100f).toInt().coerceIn(0, 99)
                    AiMenuDownloadRow(
                        label = strings.lyricsSyncDownloading(pct),
                        cancelLabel = strings.lyricsSyncModelCancel,
                        progress = syncModelState.progress,
                        inkColor = inkColor,
                        accentColor = accentColor,
                        onCancel = syncActions.onCancelModelDownload,
                    )
                }

                syncActions.aligning -> {
                    val pct = (syncActions.progress * 100f).toInt().coerceIn(0, 99)
                    AiMenuBusyRow(
                        label = strings.lyricsSyncInProgress(pct),
                        inkColor = inkColor,
                        accentColor = accentColor,
                    )
                }

                else -> {
                    val isError = syncActions.error != null
                    val label = when {
                        isError -> "${strings.lyricsSyncFailed} · ${strings.lyricsSyncRetry}"
                        syncModelState is LyricsModelState.Ready -> strings.lyricsSyncButton
                        else -> strings.lyricsSyncButtonWithSize
                    }
                    AiMenuActionRow(
                        title = label,
                        active = false,
                        isError = isError,
                        inkColor = inkColor,
                        accentColor = accentColor,
                        onClick = syncActions.onSyncTrack,
                    )
                }
            }
        }

        // 2. Lyrics Translation row
        if (showTranslateRow) {
            val downloadingTranslateId = listOf(
                AiModelId.TranslateEnRu,
                AiModelId.TranslateRuEn,
            ).firstOrNull { modelStates[it] is AiModelState.Downloading }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                when {
                    downloadingTranslateId != null -> {
                        val dl = modelStates[downloadingTranslateId] as AiModelState.Downloading
                        val pct = (dl.progress * 100f).toInt().coerceIn(0, 99)
                        AiMenuDownloadRow(
                            label = strings.aiModelDownloading(pct),
                            cancelLabel = strings.aiModelCancel,
                            progress = dl.progress,
                            inkColor = inkColor,
                            accentColor = accentColor,
                            onCancel = { aiActions.onCancelModelDownload(downloadingTranslateId) },
                        )
                    }

                    aiActions.translating -> {
                        val pct = (aiActions.translateProgress * 100f).toInt().coerceIn(0, 99)
                        AiMenuBusyRow(
                            label = strings.lyricsTranslating(pct),
                            inkColor = inkColor,
                            accentColor = accentColor,
                        )
                    }

                    else -> {
                        val active = aiActions.translationVisible
                        val isError = aiActions.translateError != null && !active
                        val label = when {
                            active -> strings.lyricsTranslateHide
                            isError -> strings.lyricsTranslateFailed
                            else -> strings.lyricsTranslateButton
                        }
                        AiMenuActionRow(
                            title = label,
                            active = active,
                            isError = isError,
                            inkColor = inkColor,
                            accentColor = accentColor,
                            onClick = aiActions.onToggleTranslation,
                        )
                    }
                }
                Text(
                    text = strings.playerAiLineTranslateHint,
                    color = mutedInk,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        // 3. Karaoke row + inline Vocal Level slider
        if (showKaraokeRow) {
            val karaokeModelState = modelStates[AiModelId.Karaoke]
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    karaokeModelState is AiModelState.Downloading -> {
                        val pct = (karaokeModelState.progress * 100f).toInt().coerceIn(0, 99)
                        AiMenuDownloadRow(
                            label = strings.aiModelDownloading(pct),
                            cancelLabel = strings.aiModelCancel,
                            progress = karaokeModelState.progress,
                            inkColor = inkColor,
                            accentColor = accentColor,
                            onCancel = { aiActions.onCancelModelDownload(AiModelId.Karaoke) },
                        )
                    }

                    aiActions.karaokeSeparating -> {
                        val pct = (aiActions.karaokeProgress * 100f).toInt().coerceIn(0, 99)
                        AiMenuBusyRow(
                            label = strings.karaokeSeparating(pct),
                            cancelLabel = strings.aiModelCancel,
                            onCancel = aiActions.onCancelKaraokeSeparation,
                            inkColor = inkColor,
                            accentColor = accentColor,
                        )
                    }

                    else -> {
                        val active = aiActions.karaokeActive
                        val isError = aiActions.karaokeError != null && !active
                        val label = when {
                            active -> strings.karaokeActiveLabel
                            isError -> strings.karaokeFailed
                            else -> strings.karaokeButton
                        }
                        AiMenuActionRow(
                            title = label,
                            active = active,
                            isError = isError,
                            inkColor = inkColor,
                            accentColor = accentColor,
                            onClick = aiActions.onToggleKaraoke,
                        )
                    }
                }

                if (aiActions.karaokeActive) {
                    val vocalLevel = aiActions.karaokeVocalLevel.coerceIn(0f, 1f)
                    val pct = (vocalLevel * 100f).roundToInt()
                    val sliderShape = RoundedCornerShape(12.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(sliderShape)
                            .background(inkColor.copy(alpha = 0.07f))
                            .border(1.dp, inkColor.copy(alpha = 0.10f), sliderShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = strings.karaokeVocalLevelLabel(pct),
                            color = inkColor.copy(alpha = 0.88f),
                            fontSize = 12.sp,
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

        // 4. AI DJ Key badge footer
        if (trackKey != null) {
            Spacer(Modifier.height(2.dp))
            val chipShape = RoundedCornerShape(999.dp)
            Row(
                modifier = Modifier
                    .clip(chipShape)
                    .background(inkColor.copy(alpha = 0.08f))
                    .border(1.dp, inkColor.copy(alpha = 0.12f), chipShape)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.85f)),
                )
                Text(
                    text = strings.playerAiDjKeyLabel(trackKey),
                    color = inkColor.copy(alpha = 0.82f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AiMenuActionRow(
    title: String,
    active: Boolean,
    isError: Boolean,
    inkColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        active -> accentColor.copy(alpha = if (hovered) 0.24f else 0.18f)
        hovered -> inkColor.copy(alpha = 0.12f)
        else -> inkColor.copy(alpha = 0.07f)
    }
    val border = when {
        active -> accentColor.copy(alpha = 0.52f)
        isError -> YaWaveTheme.colors.messageColorErrorTextEnabled.copy(alpha = 0.45f)
        else -> inkColor.copy(alpha = 0.10f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            color = if (isError) {
                YaWaveTheme.colors.messageColorErrorTextEnabled
            } else {
                inkColor.copy(alpha = if (active) 0.98f else 0.90f)
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (active) {
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
        }
    }
}

@Composable
private fun AiMenuBusyRow(
    label: String,
    inkColor: Color,
    accentColor: Color,
    cancelLabel: String? = null,
    onCancel: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(inkColor.copy(alpha = 0.08f))
            .border(1.dp, inkColor.copy(alpha = 0.12f), shape)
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
                color = accentColor,
                trackColor = inkColor.copy(alpha = 0.16f),
            )
            Text(
                text = label,
                color = inkColor.copy(alpha = 0.90f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (cancelLabel != null && onCancel != null) {
            Text(
                text = cancelLabel,
                color = inkColor.copy(alpha = 0.68f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clip(CircleShape)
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
    inkColor: Color,
    accentColor: Color,
    onCancel: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(inkColor.copy(alpha = 0.08f))
            .border(1.dp, inkColor.copy(alpha = 0.12f), shape)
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
                color = inkColor.copy(alpha = 0.92f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = cancelLabel,
                color = inkColor.copy(alpha = 0.68f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clip(CircleShape)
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
                .background(inkColor.copy(alpha = 0.14f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(clampedProgress)
                    .clip(CircleShape)
                    .background(accentColor),
            )
        }
    }
}

/**
 * Anchored frosted-glass popup for Desktop fullscreen players (V1 & V2).
 */
@Composable
internal fun PlayerAiDesktopPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    preferAbove: Boolean = false,
) {
    val shape = RoundedCornerShape(16.dp)
    val surfaceBg = if (isDarkSurface) {
        Color(0xFF1A1A1E).copy(alpha = 0.94f)
    } else {
        Color(0xFFF6F6F8).copy(alpha = 0.96f)
    }
    val borderColor = if (isDarkSurface) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.10f)
    }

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
                .background(surfaceBg, shape)
                .border(1.dp, borderColor, shape)
                .padding(14.dp),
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
 * Self-contained Desktop AI button + anchored frosted popup (used directly in V1 Desktop).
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
 * Frosted bottom sheet overlay with scrim dismiss for Mobile fullscreen players (V1 & V2).
 */
@Composable
internal fun PlayerAiMobileSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    isDarkSurface: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
) {
    val sheetBg = if (isDarkSurface) {
        Color(0xFF1A1A1E).copy(alpha = 0.96f)
    } else {
        Color(0xFFF6F6F8).copy(alpha = 0.98f)
    }
    YaMobileBottomSheetOverlay(
        expanded = visible,
        onDismissRequest = onDismiss,
        backgroundColor = sheetBg,
    ) {
        PlayerAiFeaturesMenuContent(
            onDismiss = onDismiss,
            isDarkSurface = isDarkSurface,
            accentColor = accentColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
