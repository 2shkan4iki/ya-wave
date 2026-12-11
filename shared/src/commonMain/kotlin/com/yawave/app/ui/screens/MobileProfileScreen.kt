package com.yawave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun MobileProfileScreen(
    state: AppUiState,
    store: AppStore,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val strings = LocalStrings.current
    val topPadding = LocalMobileTopOverlayPadding.current
    val bottomPadding = LocalMobileBottomOverlayPadding.current

    RegisterMobileTopBar(
        enabled = true,
        title = strings.navProfile,
    )

    val headerGradient = remember {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF172430),
                Color(0xFF1F1A28),
                Color(0xFF210D17),
            ),
        )
    }
    val plusRingBrush = remember {
        Brush.horizontalGradient(
            colors = listOf(
                Color(0xFFFD5A53),
                Color(0xFFB04AA0),
                Color(0xFF4C60F7),
            ),
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledContent),
        contentPadding = PaddingValues(
            top = topPadding,
            bottom = bottomPadding + 24.dp,
        ),
    ) {
        item(key = "profile_card") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .background(headerGradient)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.hasPlus) plusRingBrush else SolidColor(colors.outlineColorPrimaryDisabled),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        CoverImage(
                            url = state.avatarUrl,
                            size = 54.dp,
                            round = true,
                            requestPx = 200,
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.accountName.ifBlank { strings.userFallback },
                        fontFamily = typo.headlineFontFamily,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.accountLogin.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = state.accountLogin,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        item(key = "profile_menu_card") {
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.controlsColorSecondaryDefaultEnabled),
            ) {
                ProfileMenuRow(
                    title = strings.settings,
                    showDivider = true,
                    onClick = { store.navigate(AppRoute.Settings) },
                )
                ProfileMenuRow(
                    title = strings.aboutApp,
                    showDivider = true,
                    onClick = { store.openModal(ActiveModal.About) },
                )
                ProfileMenuRow(
                    title = strings.logout,
                    titleColor = colors.messageColorErrorTextEnabled,
                    showDivider = false,
                    onClick = onLogout,
                )
            }
        }
    }
}

@Composable
private fun ProfileMenuRow(
    title: String,
    titleColor: Color = YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 17.sp,
                modifier = Modifier.weight(1f),
            )
            YaIcon(
                icon = YaIconId.ArrowRight,
                size = 18.dp,
                tint = colors.controlsColorPrimaryTextEnabled,
            )
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.outlineColorPrimaryDisabled),
            )
        }
    }
}
