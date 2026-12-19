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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.sync.discovery.ProximityRoomCandidate
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProximityJoinSheet(
    candidate: ProximityRoomCandidate,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val compat = candidate.evaluateCompatibility()
    val restrictedLabels = compat.restrictedFeatures
        .sortedBy { it.ordinal }
        .map { formatFeatureLabel(it, strings) }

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
                    text = "BLE • ${candidate.rssiDbm} dBm • v${candidate.roomVersion} (${candidate.compatibilityTag})",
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

            if (!compat.isCompatible) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.messageColorErrorTextEnabled.copy(alpha = 0.14f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = strings.offlineRoomCompatibilityIncompatible,
                        color = colors.messageColorErrorTextEnabled,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = formatIncompatibilityMessage(compat, strings),
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            } else if (compat.isDowngraded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.controlsColorSecondaryCardEnabled)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "${strings.offlineRoomCompatibilityLimitedMode} · v${compat.effectiveVersion}",
                        color = colors.controlsColorPrimaryDefaultEnabled,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = if (restrictedLabels.isNotEmpty()) {
                            "${strings.offlineRoomDowngradedNotice} (${strings.offlineRoomRestrictedFeaturesLabel}: ${restrictedLabels.joinToString(", ")})"
                        } else {
                            strings.offlineRoomDowngradedNotice
                        },
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            YaPillButton(
                text = "Подключиться",
                primary = true,
                enabled = compat.isCompatible,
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
