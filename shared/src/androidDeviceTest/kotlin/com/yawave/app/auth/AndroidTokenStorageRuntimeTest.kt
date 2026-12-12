package com.yawave.app.auth

import androidx.test.platform.app.InstrumentationRegistry
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.ui.assets.PlatformAssetStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AndroidTokenStorageRuntimeTest {
    @Test
    fun freshInstanceRestoresAccountIdentityAndExistingInstanceSeesReplacementAndLogout() = withStorage {
        val reader = createTokenStorage()
        val writer = createTokenStorage()
        val first = session(101L)
        writer.saveSession(first)
        assertEquals(first, reader.loadSession())
        assertEquals(first, createTokenStorage().loadSession())

        val replacement = session(202L)
        writer.saveSession(replacement)
        assertEquals(replacement, reader.loadSession())

        writer.clearSession()
        assertNull(reader.loadSession())
        assertNull(createTokenStorage().loadSession())
    }

    @Test
    fun malformedAccountMetadataDoesNotInventAnAccountIdentity() = withStorage {
        val session = session(101L)
        createTokenStorage().saveSession(session)
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("yawave_auth", android.content.Context.MODE_PRIVATE)
            .edit().putString("account_status", "{broken").commit()

        val restored = createTokenStorage().loadSession()
        assertEquals(session.accessToken, restored?.accessToken)
        assertNull(restored?.accountStatus)
    }

    private fun session(uid: Long) = AuthSession(
        accessToken = "test-access-$uid",
        refreshToken = "test-refresh-$uid",
        expiresAtEpochSec = 9_000_000_000L,
        accountStatus = AccountStatusResult(account = AccountInfo(uid = uid)),
    )

    private fun withStorage(block: () -> Unit) {
        PlatformAssetStorage.init(InstrumentationRegistry.getInstrumentation().targetContext)
        val storage = createTokenStorage()
        val original = storage.loadSession()
        try {
            block()
        } finally {
            if (original == null) storage.clearSession() else storage.saveSession(original)
        }
    }
}
