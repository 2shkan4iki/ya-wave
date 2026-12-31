package com.yawave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelManager
import com.yawave.app.ai.AiModelState
import com.yawave.app.ai.translate.LyricsTranslationTarget
import com.yawave.app.ui.components.SettingsSliderTrack
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.formatStorageSizeBytes
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiSettingsContent(
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val modelStates by store.aiModelStates.collectAsState()
    var cacheRefreshEpoch by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        AiModelManager.refreshAll()
    }

    val headerShape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(headerShape)
            .background(colors.backgroundColorPrimaryEnabledPopover)
            .border(1.dp, colors.outlineColorPrimaryDisabled, headerShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = strings.aiRuntimeHeaderTitle,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = strings.aiRuntimeHeaderDesc,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )
    }

    SettingSectionGroup(title = strings.aiSectionLyricsSync) {
        SettingItemRow(
            title = strings.lyricsAutoSyncTitle,
            description = strings.lyricsAutoSyncDesc,
            toggle = true,
            checked = state.autoSyncLyrics,
            enabled = AiModelManager.isModelSupported(AiModelId.LyricsSync),
            onClick = {
                val next = !state.autoSyncLyrics
                store.setAutoSyncLyrics(next)
                if (next && !AiModelManager.isModelReady(AiModelId.LyricsSync)) {
                    store.downloadLyricsSyncModel(syncCurrentAfter = true)
                }
            },
        )
        AiModelRow(
            id = AiModelId.LyricsSync,
            title = strings.lyricsSyncModelTitle,
            subtitle = null,
            modelState = modelStates[AiModelId.LyricsSync] ?: AiModelState.NotDownloaded,
            onDownload = { store.downloadAiModel(AiModelId.LyricsSync) },
            onCancel = { store.cancelAiModelDownload(AiModelId.LyricsSync) },
            onDelete = { store.deleteAiModel(AiModelId.LyricsSync) },
        )
    }

    SettingSectionGroup(title = strings.aiSectionTranslation) {
        SettingItemRow(
            title = strings.aiTranslateAutoTitle,
            description = strings.aiTranslateAutoDesc,
            toggle = true,
            checked = state.lyricsTranslationEnabled,
            enabled = AiModelManager.isModelSupported(AiModelId.TranslateEnRu),
            onClick = { store.setLyricsTranslationEnabled(!state.lyricsTranslationEnabled) },
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.aiTranslateTargetTitle,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            val targets = listOf(
                LyricsTranslationTarget.Auto to strings.aiTranslateTargetAuto,
                LyricsTranslationTarget.Russian to strings.aiTranslateTargetRu,
                LyricsTranslationTarget.English to strings.aiTranslateTargetEn,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((target, label) in targets) {
                    YaPillButton(
                        text = label,
                        onClick = { store.setLyricsTranslationTarget(target) },
                        primary = state.lyricsTranslationTarget == target,
                        height = 34.dp,
                        horizontalPadding = 14.dp,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        AiModelRow(
            id = AiModelId.TranslateEnRu,
            title = strings.aiTranslateModelEnRuTitle,
            subtitle = null,
            modelState = modelStates[AiModelId.TranslateEnRu] ?: AiModelState.NotDownloaded,
            onDownload = { store.downloadAiModel(AiModelId.TranslateEnRu) },
            onCancel = { store.cancelAiModelDownload(AiModelId.TranslateEnRu) },
            onDelete = { store.deleteAiModel(AiModelId.TranslateEnRu) },
        )

        AiModelRow(
            id = AiModelId.TranslateRuEn,
            title = strings.aiTranslateModelRuEnTitle,
            subtitle = null,
            modelState = modelStates[AiModelId.TranslateRuEn] ?: AiModelState.NotDownloaded,
            onDownload = { store.downloadAiModel(AiModelId.TranslateRuEn) },
            onCancel = { store.cancelAiModelDownload(AiModelId.TranslateRuEn) },
            onDelete = { store.deleteAiModel(AiModelId.TranslateRuEn) },
        )
    }

    SettingSectionGroup(title = strings.aiSectionDjMix) {
        SettingItemRow(
            title = strings.aiDjEnableTitle,
            description = strings.aiDjEnableDesc,
            toggle = true,
            checked = state.djAiAnalysisEnabled,
            enabled = AiModelManager.isModelSupported(AiModelId.DjMixAi),
            onClick = { store.setDjAiAnalysisEnabled(!state.djAiAnalysisEnabled) },
        )

        AiModelRow(
            id = AiModelId.DjMixAi,
            title = strings.aiDjModelTitle,
            subtitle = strings.aiDjModelDesc,
            modelState = modelStates[AiModelId.DjMixAi] ?: AiModelState.NotDownloaded,
            onDownload = { store.downloadAiModel(AiModelId.DjMixAi) },
            onCancel = { store.cancelAiModelDownload(AiModelId.DjMixAi) },
            onDelete = { store.deleteAiModel(AiModelId.DjMixAi) },
        )
    }

    SettingSectionGroup(title = strings.aiSectionKaraoke) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.aiKaraokeDefaultVocalTitle,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = strings.aiKaraokeDefaultVocalDesc,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            val vocalLevel = state.karaokeDefaultVocalLevel.coerceIn(0f, 1f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsSliderTrack(
                    fraction = vocalLevel,
                    onFractionChange = store::setKaraokeDefaultVocalLevel,
                    modifier = Modifier.weight(1f),
                    pointerInputKey = "karaoke_default_vocal_level",
                    fillThumb = false,
                )
                Text(
                    text = "${(vocalLevel * 100f).roundToInt()}%",
                    modifier = Modifier.width(48.dp),
                    textAlign = TextAlign.End,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        AiModelRow(
            id = AiModelId.Karaoke,
            title = strings.aiKaraokeModelTitle,
            subtitle = strings.aiKaraokeModelDesc,
            modelState = modelStates[AiModelId.Karaoke] ?: AiModelState.NotDownloaded,
            onDownload = { store.downloadAiModel(AiModelId.Karaoke) },
            onCancel = { store.cancelAiModelDownload(AiModelId.Karaoke) },
            onDelete = { store.deleteAiModel(AiModelId.Karaoke) },
        )
    }

    SettingSectionGroup(title = strings.aiSectionStorage) {
        val aiCacheBytes = remember(cacheRefreshEpoch, modelStates) {
            AiModelManager.totalAiCacheBytes()
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = strings.aiClearCacheTitle,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = strings.aiClearCacheDesc(formatStorageSizeBytes(aiCacheBytes)),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
            YaPillButton(
                text = strings.aiClearCacheAction,
                onClick = {
                    store.clearAiCache()
                    cacheRefreshEpoch++
                },
                enabled = aiCacheBytes > 0L,
                height = 34.dp,
                horizontalPadding = 12.dp,
            )
        }
    }
}

@Composable
private fun AiModelRow(
    id: AiModelId,
    title: String,
    subtitle: String?,
    modelState: AiModelState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val statusText = when (modelState) {
        is AiModelState.Ready -> strings.aiModelReady(formatStorageSizeBytes(modelState.sizeBytes))
        is AiModelState.Downloading -> strings.aiModelDownloading((modelState.progress * 100f).toInt().coerceIn(0, 99))
        AiModelState.Unsupported -> strings.aiModelUnsupported
        is AiModelState.Error -> strings.aiModelError(modelState.message)
        AiModelState.NotDownloaded -> strings.aiModelNotDownloaded(
            formatStorageSizeBytes(AiModelManager.estimatedTotalBytes(id)),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                Text(
                    text = statusText,
                    color = when (modelState) {
                        is AiModelState.Error -> colors.messageColorErrorTextEnabled
                        is AiModelState.Ready -> colors.controlsColorPrimaryDefaultEnabled
                        else -> colors.controlsColorPrimaryTextEnabled
                    },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (modelState is AiModelState.Ready) FontWeight.Medium else FontWeight.Normal,
                )
            }

            when (modelState) {
                is AiModelState.Downloading -> {
                    YaPillButton(
                        text = strings.aiModelCancel,
                        onClick = onCancel,
                        height = 34.dp,
                        horizontalPadding = 12.dp,
                    )
                }
                is AiModelState.Ready -> {
                    YaPillButton(
                        text = strings.aiModelDelete,
                        onClick = onDelete,
                        destructive = true,
                        height = 34.dp,
                        horizontalPadding = 12.dp,
                    )
                }
                AiModelState.Unsupported -> Unit
                AiModelState.NotDownloaded,
                is AiModelState.Error,
                -> {
                    YaPillButton(
                        text = strings.aiModelDownload,
                        onClick = onDownload,
                        height = 34.dp,
                        horizontalPadding = 12.dp,
                    )
                }
            }
        }

        if (modelState is AiModelState.Downloading) {
            val clampedProgress = if (modelState.progress.isFinite()) modelState.progress.coerceIn(0f, 1f) else 0f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorSecondaryDefaultEnabled),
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
}
