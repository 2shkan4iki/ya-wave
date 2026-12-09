package com.yawave.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.LoginScreen
import com.yawave.app.ui.ProfileScreen

private val YaWaveColorScheme = darkColorScheme(
    primary = Color(0xFFFFCC00),
    background = Color(0xFF0E0E10),
    surface = Color(0xFF18181B),
    onBackground = Color(0xFFF4F4F5),
    onSurface = Color(0xFFF4F4F5),
)

@Composable
@Preview
fun App() {
    val platformName = remember { getPlatform().name }
    val scope = rememberCoroutineScope()
    val api = remember { YaMusicApi() }
    val storage = remember { createTokenStorage() }
    val authController = remember(scope) {
        AuthController(
            api = api,
            storage = storage,
            platformName = platformName,
            scope = scope,
        )
    }
    val authState by authController.state.collectAsState()

    DisposableEffect(api) {
        onDispose { api.close() }
    }

    MaterialTheme(colorScheme = YaWaveColorScheme) {
        when (val state = authState) {
            AuthUiState.CheckingSession -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }

            is AuthUiState.LoggedOut -> {
                LoginScreen(
                    state = state,
                    onStartDeviceFlow = authController::startDeviceFlow,
                    onCancelDeviceFlow = authController::cancelDeviceFlow,
                    onOpenVerificationUrl = authController::openVerificationPage,
                )
            }

            is AuthUiState.Authenticated -> {
                ProfileScreen(
                    status = state.accountStatus,
                    platformName = platformName,
                    onLogout = authController::logout,
                )
            }
        }
    }
}
