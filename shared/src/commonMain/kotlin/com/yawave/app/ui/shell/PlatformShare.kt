package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable

/**
 * Returns a platform-native share launcher `(url, title) -> Boolean`.
 *
 * On Android and iOS, opens the OS share sheet and returns `true`.
 * On JVM desktop, returns `false` so callers fall back to copying to clipboard.
 */
@Composable
expect fun rememberPlatformShare(): (url: String, title: String?) -> Boolean

internal fun shouldUseDirectSystemShare(
    isMobilePlatform: Boolean,
    isMobileLayout: Boolean,
): Boolean = isMobilePlatform || isMobileLayout

internal fun shareOrCopyLink(
    url: String,
    title: String? = null,
    useSystemShare: Boolean,
    platformShare: (String, String?) -> Boolean,
    copyToClipboard: (String) -> Unit,
    showCopiedToast: () -> Unit,
) {
    if (useSystemShare && platformShare(url, title)) {
        return
    }
    copyToClipboard(url)
    showCopiedToast()
}
