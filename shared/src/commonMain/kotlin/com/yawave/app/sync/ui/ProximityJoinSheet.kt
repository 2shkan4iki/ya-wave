package com.yawave.app.sync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.sync.discovery.ProximityRoomCandidate
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.theme.YaWaveTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProximityJoinSheet(
    candidate: ProximityRoomCandidate,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val trackText = listOfNotNull(
        candidate.currentTrackArtist?.takeIf { it.isNotBlank() },
        candidate.currentTrackTitle?.takeIf { it.isNotBlank() },
    ).joinToString(" — ")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.backgroundColorPrimaryEnabledPopover,
        contentColor = colors.controlsColorPrimaryTextEnabledVariant,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(colors.outlineColorPrimaryDisabled.copy(alpha = 0.6f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.45f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.Vibe,
                    size = 26.dp,
                    tint = colors.controlsColorPrimaryDefaultEnabled,
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.controlsColorSecondaryCardEnabled)
                    .border(
                        1.dp,
                        colors.outlineColorPrimaryDisabled.copy(alpha = 0.45f),
                        RoundedCornerShape(100.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "BLE • ${candidate.rssiDbm} dBm",
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Text(
                text = "Рядом группа ${candidate.hostName}",
                fontFamily = typo.headlineFontFamily,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (trackText.isNotBlank()) {
                Text(
                    text = "Сейчас играет: $trackText",
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(4.dp))

            YaPillButton(
                text = "Подключиться",
                primary = true,
                onClick = onAccept,
                height = 46.dp,
                modifier = Modifier.fillMaxWidth(),
            )

            YaPillButton(
                text = "Не сейчас",
                primary = false,
                onClick = onDismiss,
                height = 44.dp,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(4.dp))
        }
    }
}
