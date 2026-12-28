package com.yawave.app.ui.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide bus for incoming external deep links (Android Intents, iOS onOpenURL,
 * Desktop CLI arguments / OpenURIHandler). Queues the latest URL until an active
 * [AppStore] consumes it.
 */
object DeepLinkBus {
    private val _pendingUrl = MutableStateFlow<String?>(null)
    val pendingUrl: StateFlow<String?> = _pendingUrl.asStateFlow()

    fun emit(url: String?) {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return
        _pendingUrl.value = trimmed
    }

    fun consume(expected: String? = null): String? {
        while (true) {
            val current = _pendingUrl.value ?: return null
            if (expected != null && current != expected) return null
            if (_pendingUrl.compareAndSet(current, null)) return current
        }
    }
}

/**
 * Runtime launch flags (e.g. `--onboarding` or `YAWAVE_FORCE_ONBOARDING=1`) for testing
 * the first-login onboarding menu without resetting saved settings.
 */
object OnboardingLaunchConfig {
    var forceShowOnboarding: Boolean = false
}
