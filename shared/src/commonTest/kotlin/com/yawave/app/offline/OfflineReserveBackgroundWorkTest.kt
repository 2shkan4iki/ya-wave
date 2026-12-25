package com.yawave.app.offline

import com.yawave.app.auth.AuthSession
import com.yawave.app.auth.CURRENT_SESSION_SCHEMA_VERSION
import com.yawave.app.auth.TokenStorage
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.PersistedSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineReserveBackgroundWorkTest {
    private class Tokens : TokenStorage {
        var session: AuthSession? = AuthSession(
            "test-token",
            accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = true)),
            sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
        )
        override fun getOrCreateDeviceId() = "test-device"
        override fun loadSession() = session
        override fun saveSession(session: AuthSession) { this.session = session }
        override fun clearSession() { session = null }
    }

    private class Settings : AppSettingsStorage {
        var value = PersistedSettings(audioQuality = 2, lang = "en")
        override fun load() = value
        override fun save(settings: PersistedSettings) { value = settings }
    }

    private class Catalog : OfflineReserveCatalog {
        val tracks = mutableMapOf<String, OfflineTrackMeta>()
        val discarded = mutableListOf<String>()
        override fun loadIndex() = tracks.values.toList()
        override fun isDownloaded(trackId: String) = trackId in tracks
        override fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean = false
        override fun removeAutomaticOwners(trackId: String): Boolean { tracks.remove(trackId); return true }
        override fun importDownload(download: OfflineReserveDownload): Result<Unit> = runCatching {
            tracks[download.meta.id] = download.meta
        }
        override fun discardStaged(path: String) { discarded += path }
    }

    private class Fixture {
        val tokens = Tokens()
        val settings = Settings()
        val store = InMemoryOfflineWaveStore()
        val catalog = Catalog()
        var clients = 0
        var downloads = 0
        var lastApiTier: SubscriptionTier? = null
        var onDownload: suspend () -> Unit = {}
        suspend fun prepare() {
            val track = OfflineTrackMeta(id = "one", title = "One", sizeBytes = 1L)
            store.save("42", OfflineWaveSnapshot(
                settings = OfflineWaveSettings(autoWaveEnabled = true),
                downloadJobs = listOf(OfflineWaveDownloadJob("one", OfflineTrackOwner.AutoWave, track = track)),
            ))
        }
        suspend fun run(expectedUid: String? = "42", nowMs: () -> Long = { 1_000L }): OfflineReserveRunResult {
            var createdApi: YaMusicApi? = null
            val res = runOfflineReserveBackgroundWork(
                expectedUid, tokens, settings, store, catalog = { uid -> assertEquals("42", uid); catalog },
                createApi = { token, deviceId ->
                    clients++
                    assertEquals("test-token", token)
                    assertEquals("test-device", deviceId())
                    YaMusicApi(HttpClient(MockEngine { error("Background fixture must not use network") }), initialToken = token)
                        .also { createdApi = it }
                },
                downloader = { track: Track, owner ->
                    lastApiTier = createdApi?.subscriptionTier
                    downloads++
                    onDownload()
                    OfflineReserveDownload(OfflineTrackMeta(
                        id = track.id, title = track.title, sizeBytes = 1L, accountUid = "42", owners = setOf(owner),
                    ), "stage")
                },
                nowMs = nowMs,
            )
            return res
        }
    }

    @Test
    fun restoredJobsRunWithoutUiAndAreRemovedOnSuccess() = runTest {
        val fixture = Fixture()
        fixture.prepare()
        val result = fixture.run()
        assertEquals(1, result.completed)
        assertFalse(result.cancelled)
        assertEquals(1, fixture.downloads)
        assertTrue(fixture.store.load("42").downloadJobs.isEmpty())
        assertEquals(setOf(OfflineTrackOwner.AutoWave), fixture.catalog.tracks.getValue("one").owners)
    }

    @Test
    fun oldWorkerCannotRunForReplacementAccountOrUnknownUid() = runTest {
        val fixture = Fixture()
        fixture.prepare()
        assertTrue(fixture.run("43").cancelled)
        fixture.tokens.session = fixture.tokens.session!!.copy(accountStatus = AccountStatusResult())
        assertTrue(fixture.run().cancelled)
        assertEquals(0, fixture.clients)
        assertEquals(1, fixture.store.load("42").downloadJobs.size)
    }

    @Test
    fun disabledOrManualOfflineReserveNeverCreatesClient() = runTest {
        val fixture = Fixture()
        fixture.prepare()
        fixture.settings.value = fixture.settings.value.copy(offlineMode = true)
        assertTrue(fixture.run().cancelled)
        fixture.settings.value = fixture.settings.value.copy(offlineMode = false)
        fixture.store.update("42") {
            it.copy(settings = OfflineWaveSettings(autoWaveEnabled = false, autoLikesEnabled = false))
        }
        assertEquals(0, fixture.run().completed)
        assertEquals(0, fixture.clients)
    }

    @Test
    fun workerPreservesProcessWideOfflineGuard() = runTest {
        val fixture = Fixture()
        fixture.prepare()
        val previous = HttpClientFactory.offlineMode
        HttpClientFactory.offlineMode = true
        try {
            assertTrue(fixture.run().cancelled)
            assertTrue(HttpClientFactory.offlineMode)
            assertEquals(0, fixture.clients)
        } finally { HttpClientFactory.offlineMode = previous }
    }

    @Test
    fun logoutOrOfflinePolicyDuringTransferDiscardsStagingAndRetainsJob() = runTest {
        for (logout in listOf(true, false)) {
            val fixture = Fixture()
            fixture.prepare()
            val release = CompletableDeferred<Unit>()
            fixture.onDownload = { release.await() }
            val running = async { fixture.run() }
            runCurrent()
            assertEquals(1, fixture.downloads)
            if (logout) fixture.tokens.clearSession()
            else fixture.settings.value = fixture.settings.value.copy(offlineMode = true)
            release.complete(Unit)
            assertTrue(running.await().cancelled)
            assertTrue(fixture.catalog.tracks.isEmpty())
            assertEquals(listOf("stage"), fixture.catalog.discarded)
            assertEquals(1, fixture.store.load("42").downloadJobs.size)
        }
    }

    @Test
    fun freeAndLegacyOptInSessionsRunWithTruthfulTierAndDefaultOptOutSkips() = runTest {
        val nonPlusFixture = Fixture()
        nonPlusFixture.prepare()
        nonPlusFixture.tokens.session = AuthSession(
            "test-token",
            accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = false)),
            sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
        )
        val nonPlusResult = nonPlusFixture.run()
        assertFalse(nonPlusResult.cancelled)
        assertEquals(1, nonPlusResult.completed)
        assertEquals(1, nonPlusFixture.clients)
        assertEquals(SubscriptionTier.Free, nonPlusFixture.lastApiTier)

        val legacyFixture = Fixture()
        legacyFixture.prepare()
        legacyFixture.tokens.session = AuthSession(
            "test-token",
            accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = true)),
            sessionSchemaVersion = 0,
        )
        val legacyResult = legacyFixture.run()
        assertFalse(legacyResult.cancelled)
        assertEquals(1, legacyResult.completed)
        assertEquals(1, legacyFixture.clients)
        assertEquals(SubscriptionTier.Unknown, legacyFixture.lastApiTier)

        val defaultOptOutFixture = Fixture()
        defaultOptOutFixture.tokens.session = AuthSession(
            "test-token",
            accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = false)),
            sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
        )
        defaultOptOutFixture.store.save("42", OfflineWaveSnapshot(
            downloadJobs = listOf(
                OfflineWaveDownloadJob("one", OfflineTrackOwner.AutoWave, track = OfflineTrackMeta(id = "one", title = "One", sizeBytes = 1L)),
            ),
        ))
        assertEquals(0, defaultOptOutFixture.run().completed)
        assertEquals(0, defaultOptOutFixture.clients)
        assertEquals(0, defaultOptOutFixture.downloads)
    }

    @Test
    fun persistedCooldownSkipsBackgroundWorkBeforeCreatingClient() = runTest {
        val fixture = Fixture()
        fixture.prepare()
        fixture.store.update("42") {
            it.copy(
                apiCooldownUntilMs = 60_000L,
                apiCooldownKind = ProtectionEventKind.RateLimited.name,
            )
        }
        val result = fixture.run(nowMs = { 10_000L })
        assertTrue(result.cancelled)
        assertEquals(60_000L, result.blockedUntilMs)
        assertEquals(0, fixture.clients)
        assertEquals(0, fixture.downloads)
    }
}
