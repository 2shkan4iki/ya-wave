package com.yawave.app.update

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppUpdaterTest {
    @Test
    fun comparesBetaAndStableVersionsCorrectly() {
        assertTrue(isNewerVersion("1.0.0-beta.2", "1.0.0-beta.1"))
        assertTrue(isNewerVersion("1.0.0-beta.10", "1.0.0-beta.2"))
        assertTrue(isNewerVersion("1.0.0", "1.0.0-beta.1"))
        assertTrue(isNewerVersion("v1.0.1-beta.1", "1.0.0"))
        assertTrue(isNewerVersion("1.1.0", "1.0.9"))

        assertFalse(isNewerVersion("1.0.0-beta.1", "1.0.0-beta.1"))
        assertFalse(isNewerVersion("1.0.0-beta.1", "1.0.0"))
        assertFalse(isNewerVersion("1.0.0-beta.2", "1.0.0-beta.10"))
    }
}
