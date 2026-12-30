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
import com.yawave.app.lyrics.LyricsModelState
import com.yawave.app.lyrics.PlatformTinyAsrEngine
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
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

    val strings = LocalStrings.current
    val modelState by actions.modelStateFlow.collectAsState()
    if (modelState is LyricsModelState.Unsupported) return

    val pillShape = RoundedCornerShape(999.dp)
    val bg = inkColor.copy(alpha = 0.11f)
    val borderColor = inkColor.copy(alpha = 0.18f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        when {
            modelState is LyricsModelState.Downloading -> {
                val dl = modelState as LyricsModelState.Downloading
                val pct = (dl.progress * 100f).toInt().coerceIn(0, 99)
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
                            text = strings.lyricsSyncDownloading(pct),
                            color = inkColor.copy(alpha = 0.92f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = strings.lyricsSyncModelCancel,
                            color = inkColor.copy(alpha = 0.68f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = actions.onCancelModelDownload)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                    val clampedProgress = if (dl.progress.isFinite()) dl.progress.coerceIn(0f, 1f) else 0f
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
}
