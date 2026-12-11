package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
actual fun rememberPlatformShare(): (url: String, title: String?) -> Boolean =
    remember { { _, _ -> false } }
