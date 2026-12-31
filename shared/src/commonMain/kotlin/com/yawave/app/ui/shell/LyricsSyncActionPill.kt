package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelState
import com.yawave.app.ai.PlatformOnnxRuntime
import com.yawave.app.lyrics.LyricsModelState
import com.yawave.app.lyrics.PlatformTinyAsrEngine
import com.yawave.app.ui.components.SettingsSliderTrack
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

data class LyricsSyncActions(
    val aligning: Boolean,
    val progress: Float,
    val error: String?,
    val modelStateFlow: StateFlow<LyricsModelState>,
    val onSyncTrack: () -> Unit,
    val onCancelModelDownload: () -> Unit,
)

val LocalLyricsSyncActions = compositionLocalOf<LyricsSyncActions?> { null }

data class LyricsAiActions(
    val translationVisible: Boolean,
    val translations: Map<String, String>,
    val translating: Boolean,
    val translateProgress: Float,
    val translateError: String?,
    val karaokeActive: Boolean,
    val karaokeVocalLevel: Float,
    val karaokeSeparating: Boolean,
    val karaokeProgress: Float,
    val karaokeError: String?,
    val aiModelStatesFlow: StateFlow<Map<AiModelId, AiModelState>>,
    val onToggleTranslation: () -> Unit,
    val onCancelModelDownload: (AiModelId) -> Unit,
    val onToggleKaraoke: () -> Unit,
    val onSetKaraokeVocalLevel: (Float) -> Unit,
    val onCancelKaraokeSeparation: () -> Unit,
    val lyricsVisibleLines: Set<String> = emptySet(),
    val translatingSingleLine: String? = null,
    val hasLyrics: Boolean = false,
    val hasSyncedLyrics: Boolean = false,
    val currentTrackKey: String? = null,
    val onToggleSingleLineTranslation: (String) -> Unit = {},
    val onOpenAiSettings: () -> Unit = {},
)

val LocalLyricsAiActions = compositionLocalOf<LyricsAiActions?> { null }

/**
 * Compact frosted-glass pill displayed at the top of plain (unsynced) lyrics in both
 * classic [SyncedLyricsPanel] and V2 [com.yawave.app.ui.shell.v2.V2LyricsCanvas].
 * Triggers on-demand ~71 MB TinyASR model download (if needed) and runs local RU/EN alignment.
 */
@Composable
internal fun LyricsSyncActionPill(
    centered: Boolean = true,
    inkColor: Color = Color.White,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    modifier: Modifier = Modifier,
) {
    val actions = LocalLyricsSyncActions.current ?: return
    if (!PlatformTinyAsrEngine.isRuntimeSupported) return

    val modelState by actions.modelStateFlow.collectAsState()
    if (modelState is LyricsModelState.Unsupported) return

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        LyricsSyncPillContent(
            actions = actions,
            modelState = modelState,
            inkColor = inkColor,
            accentColor = accentColor,
        )
    }
}

/**
 * Unified frosted-glass AI action bar shown at the top of both synced and plain lyrics:
 * - AI Sync pill (for plain lyrics when TinyASR runtime is supported)
 * - Translate pill (on-device EN<->RU translation)
 * - Karaoke pill + inline Vocal Level slider when active
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LyricsAiActionBar(
    hasSynced: Boolean,
    centered: Boolean = true,
    inkColor: Color = Color.White,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    modifier: Modifier = Modifier,
) {
    val syncActions = LocalLyricsSyncActions.current
    val aiActions = LocalLyricsAiActions.current

    val syncModelState = syncActions?.modelStateFlow?.collectAsState()?.value
    val showSync = !hasSynced &&
        syncActions != null &&
        PlatformTinyAsrEngine.isRuntimeSupported &&
        syncModelState != null &&
        syncModelState !is LyricsModelState.Unsupported

    val showAiPills = aiActions != null && PlatformOnnxRuntime.isRuntimeSupported
    if (!showSync && !showAiPills) return

    val strings = LocalStrings.current
    val modelStates = aiActions?.aiModelStatesFlow?.collectAsState()?.value.orEmpty()
    val pillShape = RoundedCornerShape(999.dp)
    val bg = inkColor.copy(alpha = 0.11f)
    val borderColor = inkColor.copy(alpha = 0.18f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(
                8.dp,
                if (centered) Alignment.CenterHorizontally else Alignment.Start,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showSync) {
                LyricsSyncPillContent(
                    actions = syncActions,
                    modelState = syncModelState,
                    inkColor = inkColor,
                    accentColor = accentColor,
                )
            }

            if (showAiPills) {
                // Translate pill
                val downloadingTranslateId = listOf(
                    AiModelId.TranslateEnRu,
                    AiModelId.TranslateRuEn,
                ).firstOrNull { modelStates[it] is AiModelState.Downloading }

                when {
                    downloadingTranslateId != null -> {
                        val dl = modelStates[downloadingTranslateId] as AiModelState.Downloading
                        val pct = (dl.progress * 100f).toInt().coerceIn(0, 99)
                        FrostedDownloadCard(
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
                        Row(
                            modifier = Modifier
                                .clip(pillShape)
                                .background(bg)
                                .border(1.dp, borderColor, pillShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            YaSpinner(
                                size = 14.dp,
                                strokeWidth = 2.dp,
                                color = accentColor,
                                trackColor = inkColor.copy(alpha = 0.14f),
                            )
                            Text(
                                text = strings.lyricsTranslating(pct),
                                color = inkColor.copy(alpha = 0.90f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }

                    else -> {
                        val active = aiActions.translationVisible
                        val label = when {
                            active -> strings.lyricsTranslateHide
                            aiActions.translateError != null -> strings.lyricsTranslateFailed
                            else -> strings.lyricsTranslateButton
                        }
                        FrostedActionPill(
                            text = label,
                            active = active,
                            inkColor = inkColor,
                            accentColor = accentColor,
                            onClick = aiActions.onToggleTranslation,
                        )
                    }
                }

                // Karaoke pill
                val karaokeModelState = modelStates[AiModelId.Karaoke]
                when {
                    karaokeModelState is AiModelState.Downloading -> {
                        val pct = (karaokeModelState.progress * 100f).toInt().coerceIn(0, 99)
                        FrostedDownloadCard(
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
                        Row(
                            modifier = Modifier
                                .clip(pillShape)
                                .background(bg)
                                .border(1.dp, borderColor, pillShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            YaSpinner(
                                size = 14.dp,
                                strokeWidth = 2.dp,
                                color = accentColor,
                                trackColor = inkColor.copy(alpha = 0.14f),
                            )
                            Text(
                                text = strings.karaokeSeparating(pct),
                                color = inkColor.copy(alpha = 0.90f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Text(
                                text = strings.aiModelCancel,
                                color = inkColor.copy(alpha = 0.68f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(onClick = aiActions.onCancelKaraokeSeparation)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }

                    else -> {
                        val active = aiActions.karaokeActive
                        val label = when {
                            active -> strings.karaokeActiveLabel
                            aiActions.karaokeError != null -> strings.karaokeFailed
                            else -> strings.karaokeButton
                        }
                        FrostedActionPill(
                            text = label,
                            active = active,
                            inkColor = inkColor,
                            accentColor = accentColor,
                            onClick = aiActions.onToggleKaraoke,
                        )
                    }
                }
            }
        }

        if (showAiPills && aiActions.karaokeActive) {
            val vocalLevel = aiActions.karaokeVocalLevel.coerceIn(0f, 1f)
            val pct = (vocalLevel * 100f).roundToInt()
            val sliderShape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .widthIn(min = 220.dp, max = 300.dp)
                    .clip(sliderShape)
                    .background(bg)
                    .border(1.dp, borderColor, sliderShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = strings.karaokeVocalLevelLabel(pct),
                    color = inkColor.copy(alpha = 0.90f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SettingsSliderTrack(
                    fraction = vocalLevel,
                    onFractionChange = aiActions.onSetKaraokeVocalLevel,
                    modifier = Modifier.fillMaxWidth(),
                    pointerInputKey = "fullscreen_karaoke_vocal_level",
                    fillThumb = false,
                )
            }
        }
    }
}

@Composable
private fun FrostedActionPill(
    text: String,
    active: Boolean,
    inkColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val pillShape = RoundedCornerShape(999.dp)
    val bg = if (active) accentColor.copy(alpha = 0.22f) else inkColor.copy(alpha = 0.11f)
    val borderColor = if (active) accentColor.copy(alpha = 0.58f) else inkColor.copy(alpha = 0.18f)
    Row(
        modifier = Modifier
            .clip(pillShape)
            .background(bg)
            .border(1.dp, borderColor, pillShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = inkColor.copy(alpha = if (active) 0.96f else 0.90f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FrostedDownloadCard(
    label: String,
    cancelLabel: String,
    progress: Float,
    inkColor: Color,
    accentColor: Color,
    onCancel: () -> Unit,
) {
    val bg = inkColor.copy(alpha = 0.11f)
    val borderColor = inkColor.copy(alpha = 0.18f)
    Column(
        modifier = Modifier
            .widthIn(min = 210.dp, max = 300.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                    .padding(start = 12.dp)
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

@Composable
private fun LyricsSyncPillContent(
    actions: LyricsSyncActions,
    modelState: LyricsModelState,
    inkColor: Color,
    accentColor: Color,
) {
    val strings = LocalStrings.current
    val pillShape = RoundedCornerShape(999.dp)
    val bg = inkColor.copy(alpha = 0.11f)
    val borderColor = inkColor.copy(alpha = 0.18f)

    when {
        modelState is LyricsModelState.Downloading -> {
            val pct = (modelState.progress * 100f).toInt().coerceIn(0, 99)
            FrostedDownloadCard(
                label = strings.lyricsSyncDownloading(pct),
                cancelLabel = strings.lyricsSyncModelCancel,
                progress = modelState.progress,
                inkColor = inkColor,
                accentColor = accentColor,
                onCancel = actions.onCancelModelDownload,
            )
        }

        actions.aligning -> {
            val pct = (actions.progress * 100f).toInt().coerceIn(0, 99)
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(bg)
                    .border(1.dp, borderColor, pillShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                YaSpinner(
                    size = 14.dp,
                    strokeWidth = 2.dp,
                    color = accentColor,
                    trackColor = inkColor.copy(alpha = 0.14f),
                )
                Text(
                    text = strings.lyricsSyncInProgress(pct),
                    color = inkColor.copy(alpha = 0.90f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        else -> {
            val isError = actions.error != null
            val primaryText = when {
                isError -> strings.lyricsSyncFailed
                modelState is LyricsModelState.Ready -> strings.lyricsSyncButton
                else -> strings.lyricsSyncButtonWithSize
            }
            val secondaryText = if (isError) strings.lyricsSyncRetry else null
            AnimatedContent(
                targetState = primaryText to secondaryText,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "lyricsSyncPillLabel",
            ) { (primary, secondary) ->
                Row(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(bg)
                        .border(1.dp, borderColor, pillShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = actions.onSyncTrack)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = primary,
                        color = inkColor.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (secondary != null) {
                        Text(
                            text = secondary,
                            color = inkColor.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
