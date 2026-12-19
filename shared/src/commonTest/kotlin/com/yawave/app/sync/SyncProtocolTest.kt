package com.yawave.app.sync

import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.sync.engine.RoomQueueState
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomNegotiator
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomCompatibilityStatus
import com.yawave.app.sync.protocol.RoomIncompatibilityReason
import com.yawave.app.sync.protocol.SyncEqPresetType
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.SyncTransitionCurve
import com.yawave.app.sync.protocol.TrackReadySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncProtocolTest {

    @Test
    fun allEightSyncMessagesRoundTripThroughCodec() {
        val messages: List<Pair<String, SyncMessage>> = listOf(
            "PING" to SyncMessage.Ping(seq = 1L, clientSendMonoMs = 1_234L),
            "PONG" to SyncMessage.Pong(
                seq = 2L,
                clientSendMonoMs = 1_234L,
                hostRecvMonoMs = 5_240L,
                hostSendMonoMs = 5_242L,
            ),
            "LOAD_TRACK" to SyncMessage.LoadTrack(
                seq = 3L,
                commandId = "cmd-1",
                trackId = "track-42",
                title = "Night Drive",
                artists = "Artist A, Artist B",
                durationMs = 215_000L,
                fileSizeBytes = 8_400_123L,
                audioExtension = "flac",
                contentSha256Prefix = "abcdef123456",
                transferPath = "/sync/tracks/track-42",
                startPositionMs = 12_500L,
                coverPath = "/covers/track-42",
            ),
            "READY" to SyncMessage.Ready(
                seq = 4L,
                commandId = "cmd-1",
                peerId = "guest-1",
                trackId = "track-42",
                source = TrackReadySource.DOWNLOADED_FROM_HOST,
                bufferedPositionMs = 12_500L,
            ),
            "SCHEDULED_PLAY" to SyncMessage.ScheduledPlay(
                seq = 5L,
                commandId = "play-1",
                trackId = "track-42",
                targetHostMonoMs = 9_000L,
                startPositionMs = 12_500L,
            ),
            "PAUSE" to SyncMessage.Pause(
                seq = 6L,
                trackId = "track-42",
                positionMs = 45_678L,
                hostMonoMs = 42_000L,
            ),
            "SEEK" to SyncMessage.Seek(
                seq = 7L,
                trackId = "track-42",
                targetPositionMs = 90_000L,
                targetHostMonoMs = 45_000L,
                resumeAfterSeek = true,
            ),
            "HEARTBEAT" to SyncMessage.Heartbeat(
                seq = 8L,
                hostMonoMs = 46_000L,
                trackId = "track-42",
                positionMs = 91_000L,
                isPlaying = true,
                playbackRate = 1.01f,
            ),
            "QUEUE_SYNC" to SyncMessage.QueueSync(
                seq = 9L,
                queueState = RoomQueueState(
                    currentTrack = SyncTrackMetadata(
                        trackId = "track-42",
                        title = "Night Drive",
                        artists = "Artist A",
                        durationMs = 215_000L,
                        fileSizeBytes = 8_400_123L,
                        audioExtension = "flac",
                        coverUrlOrLocalPath = "/covers/track-42",
                        bpm = 124.5f,
                        introSkipMs = 4_000L,
                        outroCrossfadeMs = 8_000L,
                    ),
                    upcomingTracks = listOf(
                        SyncTrackMetadata(
                            trackId = "track-43",
                            title = "Sunrise",
                            artists = "Artist B",
                            durationMs = 180_000L,
                            fileSizeBytes = 0L,
                            audioExtension = "mp3",
                            coverUrlOrLocalPath = "https://avatars.yandex.net/get-music-content/1/cover/200x200",
                        ),
                    ),
                    transitionMode = SyncTransitionMode.DJ_MIX,
                    crossfadeDurationMs = 8_000L,
                ),
            ),
            "PRELOAD_NEXT_TRACK" to SyncMessage.PreloadNextTrack(
                seq = 10L,
                commandId = "preload-1",
                nextTrack = SyncTrackMetadata(
                    trackId = "track-43",
                    title = "Sunrise",
                    artists = "Artist B",
                    durationMs = 180_000L,
                    fileSizeBytes = 5_000_000L,
                    audioExtension = "mp3",
                    transferPath = "/sync/tracks/track-43",
                ),
                transitionMode = SyncTransitionMode.DJ_MIX,
                crossfadeDurationMs = 8_000L,
                cueInMs = 2_500L,
            ),
            "NEXT_TRACK_READY" to SyncMessage.NextTrackReady(
                seq = 11L,
                commandId = "preload-1",
                peerId = "guest-1",
                trackId = "track-43",
                source = TrackReadySource.DOWNLOADED_FROM_HOST,
            ),
            "SCHEDULE_TRANSITION" to SyncMessage.ScheduleTransition(
                seq = 12L,
                commandId = "trans-1",
                fromTrackId = "track-42",
                toTrackId = "track-43",
                transitionStartHostMonoMs = 95_000L,
                durationMs = 8_000L,
                deckACueOutMs = 200_000L,
                deckBCueInMs = 2_500L,
                deckAStartRate = 1.0f,
                deckAEndRate = 1.0f,
                deckBStartRate = 0.96f,
                deckBEndRate = 1.0f,
                incomingGainTrim = 0.92f,
                curveType = SyncTransitionCurve.S_CURVE,
                eqPresetType = SyncEqPresetType.HYBRID_CLUB,
                syncTempoBpm = 124.5f,
            ),
            "CANCEL_TRANSITION" to SyncMessage.CancelTransition(
                seq = 13L,
                commandId = "trans-1",
                reason = "manual",
            ),
            "GUEST_ACTION_REQUEST" to SyncMessage.GuestActionRequest(
                seq = 14L,
                requestId = "req-1",
                requesterPeerId = "guest-1",
                requesterName = "Alice",
                action = GuestActionKind.PLAY_TRACK,
                targetPositionMs = 15_000L,
                targetQueueIndex = 2,
                targetTrack = GuestRequestedTrack(
                    trackId = "track-99",
                    title = "Midnight",
                    artists = "Artist C",
                    albumId = "album-7",
                    albumTitle = "After Hours",
                    durationMs = 200_000L,
                    cover = "cover/uri",
                    explicit = true,
                ),
            ),
            "GUEST_ACTION_RESPONSE" to SyncMessage.GuestActionResponse(
                seq = 15L,
                requestId = "req-1",
                action = GuestActionKind.PLAY_TRACK,
                decision = GuestActionDecision.APPROVED,
                reason = "ok",
            ),
            "GUEST_PERMISSIONS_SYNC" to SyncMessage.GuestPermissionsSync(
                seq = 16L,
                permissions = GuestPlaybackPermissions(
                    pausePlay = GuestPermissionMode.ALLOW,
                    seek = GuestPermissionMode.ASK,
                    skip = GuestPermissionMode.DENY,
                    queue = GuestPermissionMode.ASK,
                ),
            ),
        )

        for ((expectedDiscriminator, original) in messages) {
            val encoded = SyncProtocolCodec.encode(original)
            assertTrue(
                encoded.contains("\"type\":\"$expectedDiscriminator\""),
                "Expected discriminator $expectedDiscriminator in $encoded",
            )
            assertTrue(
                encoded.contains("\"protocolVersion\":${SyncMessage.CURRENT_PROTOCOL_VERSION}"),
                "Expected protocolVersion=${SyncMessage.CURRENT_PROTOCOL_VERSION} in $encoded",
            )
            val decoded = SyncProtocolCodec.decode(encoded)
            assertEquals(original, decoded)
        }
    }

    @Test
    fun codecIgnoresUnknownKeysForForwardCompatibility() {
        val raw = """
            {
              "type": "HEARTBEAT",
              "protocolVersion": 1,
              "seq": 10,
              "hostMonoMs": 5000,
              "trackId": "t1",
              "positionMs": 1200,
              "isPlaying": true,
              "playbackRate": 1.0,
              "futureField": "ignored"
            }
        """.trimIndent()
        val decoded = SyncProtocolCodec.decode(raw)
        assertEquals(
            SyncMessage.Heartbeat(
                protocolVersion = 1,
                seq = 10L,
                hostMonoMs = 5000L,
                trackId = "t1",
                positionMs = 1200L,
                isPlaying = true,
                playbackRate = 1.0f,
            ),
            decoded,
        )
    }

    @Test
    fun invitePayloadUriRoundTripsWithSpecialCharacters() {
        val payload = SyncInvitePayload(
            protocolVersion = 1,
            roomId = "room-99&alpha",
            hostPlatform = "Android 15",
            transportMode = InviteTransportMode.LOCAL_HOTSPOT,
            wifiSsid = "YaWave;Home:WiFi\\5G,Test\"1",
            wifiPassphrase = "pass=word&with?specials;chars\\1",
            hostIp = "192.168.49.1",
            port = 48123,
            sessionToken = "tok+123/abc==",
            bleServiceUuid = "0000fe99-0000-1000-8000-00805f9b34fb",
        )

        val uri = payload.toUri()
        assertTrue(uri.startsWith("yawave-sync://v1?"))

        val decoded = SyncInvitePayload.fromUri(uri)
        assertEquals(payload, decoded)

        val upperSchemeUri = uri.replaceFirst("yawave-sync://v1?", "YaWave-Sync://V1?")
        assertEquals(payload, SyncInvitePayload.fromUri(upperSchemeUri))
    }

    @Test
    fun invitePayloadBuildsEscapedWifiQrAndHandlesMissingSsid() {
        val withWifi = SyncInvitePayload(
            roomId = "r1",
            hostPlatform = "iOS 18",
            transportMode = InviteTransportMode.LOCAL_HOTSPOT,
            wifiSsid = "My;Home\\Net,Test:\"A\"",
            wifiPassphrase = "p;a\\s,s:\"1\"",
            sessionToken = "sec",
        )
        assertEquals(
            "WIFI:T:WPA;S:My\\;Home\\\\Net\\,Test\\:\\\"A\\\";P:p\\;a\\\\s\\,s\\:\\\"1\\\";;",
            withWifi.toWifiQrString(),
        )

        val bleOnly = SyncInvitePayload(
            roomId = "r2",
            hostPlatform = "Desktop",
            transportMode = InviteTransportMode.BLE_ONLY,
            sessionToken = "sec2",
            bleServiceUuid = "1234",
        )
        assertNull(bleOnly.toWifiQrString())
        assertEquals(bleOnly, SyncInvitePayload.fromUri(bleOnly.toUri()))
    }

    @Test
    fun invitePayloadRejectsMalformedUris() {
        assertFailsWith<IllegalArgumentException> {
            SyncInvitePayload.fromUri("https://example.com?room=1")
        }
        assertFailsWith<IllegalArgumentException> {
            SyncInvitePayload.fromUri("yawave-sync://v2?room=1&platform=a&mode=BLE_ONLY&token=t")
        }
        assertFailsWith<IllegalArgumentException> {
            SyncInvitePayload.fromUri("yawave-sync://v1?room=1&platform=a&mode=BLE_ONLY&port=99999&token=t")
        }
    }

    @Test
    fun peerStatusDjSettingsSyncOnlineStreamAndLoadTrackTransitionRoundTrip() {
        val onlinePeer = SyncMessage.PeerStatus(
            seq = 20L,
            peerId = "guest-online",
            offlineMode = false,
            networkAvailable = true,
        )
        assertTrue(onlinePeer.canStreamOnline)

        val offlinePeer = SyncMessage.PeerStatus(
            seq = 21L,
            peerId = "guest-offline",
            offlineMode = true,
            networkAvailable = true,
        )
        assertFalse(offlinePeer.canStreamOnline)

        val noNetPeer = SyncMessage.PeerStatus(
            seq = 22L,
            peerId = "guest-nonet",
            offlineMode = false,
            networkAvailable = false,
        )
        assertFalse(noNetPeer.canStreamOnline)

        val djSync = SyncMessage.DjSettingsSync(
            seq = 23L,
            djSettings = SyncRoomDjSettings(
                djMix = true,
                djSettings = DjMixSettings(
                    engineVersion = DjEngineVersion.V2,
                    durationSec = 10f,
                ),
                crossfade = true,
                crossfadeSecs = 7,
            ),
        )

        val transitionLoad = SyncMessage.LoadTrack(
            seq = 24L,
            commandId = "cmd-trans",
            trackId = "track-77",
            title = "Transition Song",
            artists = "DJ Test",
            durationMs = 200_000L,
            fileSizeBytes = 0L,
            audioExtension = "mp3",
            transferPath = null,
            startPositionMs = 4_500L,
            isTransition = true,
            transitionDurationMs = 8_500L,
            transitionDjMode = true,
            autoPlayOnReady = true,
        )

        val onlineReady = SyncMessage.Ready(
            seq = 25L,
            commandId = "cmd-trans",
            peerId = "guest-online",
            trackId = "track-77",
            source = TrackReadySource.ONLINE_STREAM,
            bufferedPositionMs = 4_500L,
        )

        val onlineNextReady = SyncMessage.NextTrackReady(
            seq = 26L,
            commandId = "preload-77",
            peerId = "guest-online",
            trackId = "track-78",
            source = TrackReadySource.ONLINE_STREAM,
        )

        val cases: List<Pair<String, SyncMessage>> = listOf(
            "PEER_STATUS" to onlinePeer,
            "PEER_STATUS" to offlinePeer,
            "DJ_SETTINGS_SYNC" to djSync,
            "LOAD_TRACK" to transitionLoad,
            "READY" to onlineReady,
            "NEXT_TRACK_READY" to onlineNextReady,
        )
        for ((discriminator, original) in cases) {
            val encoded = SyncProtocolCodec.encode(original)
            assertTrue(encoded.contains("\"type\":\"$discriminator\""), "Missing $discriminator in $encoded")
            assertEquals(original, SyncProtocolCodec.decode(encoded))
        }

        // Legacy LOAD_TRACK without transition fields decodes with backwards-compatible defaults.
        val legacyLoadJson = """
            {
              "type": "LOAD_TRACK",
              "protocolVersion": 1,
              "seq": 30,
              "commandId": "legacy-1",
              "trackId": "t-legacy",
              "title": "Old",
              "artists": "Art",
              "durationMs": 120000,
              "fileSizeBytes": 1000,
              "audioExtension": "mp3"
            }
        """.trimIndent()
        val decodedLegacy = SyncProtocolCodec.decode(legacyLoadJson) as SyncMessage.LoadTrack
        assertFalse(decodedLegacy.isTransition)
        assertEquals(0L, decodedLegacy.transitionDurationMs)
        assertFalse(decodedLegacy.transitionDjMode)
        assertFalse(decodedLegacy.autoPlayOnReady)
    }

    @Test
    fun versionNegotiationMatrixAndFeatureWireCodes() {
        assertEquals(1, SyncMessage.CURRENT_PROTOCOL_VERSION)
        assertEquals(1, OfflineRoomVersion.CURRENT_VERSION)
        assertEquals(1, OfflineRoomVersion.MIN_COMPATIBLE_VERSION)
        assertEquals("1.0", OfflineRoomVersion.VERSION_NAME)
        assertEquals("or1-compat1", OfflineRoomVersion.COMPATIBILITY_TAG)
        assertEquals(OfflineRoomFeature.entries.toSet(), OfflineRoomFeature.defaultFeaturesForVersion(1))

        // Deterministic wire encoding & unknown future wire code tolerance
        val decodedFeatures = OfflineRoomFeature.decodeWireCodes(
            listOf("future_v99_feat", "online", "core", "unknown_x"),
        )
        assertEquals(
            setOf(OfflineRoomFeature.CORE_PLAYBACK, OfflineRoomFeature.ONLINE_STREAM_SYNC),
            decodedFeatures,
        )
        assertEquals(
            listOf("core", "online"),
            OfflineRoomFeature.encodeWireCodes(decodedFeatures),
        )

        // Tag formatting & parsing
        assertEquals("or3-compat2", OfflineRoomVersion.formatCompatibilityTag(3, 2))
        assertEquals(3 to 2, OfflineRoomVersion.parseCompatibilityTag("  OR3-COMPAT2 "))
        assertNull(OfflineRoomVersion.parseCompatibilityTag("or1-compat2"))
        assertNull(OfflineRoomVersion.parseCompatibilityTag("invalid"))

        val v1PreVersioning = OfflineRoomVersion.legacyPreVersioningCapabilities()
        val v1 = OfflineRoomVersion.LOCAL_CAPABILITIES

        // Standalone
        val standalone = OfflineRoomNegotiator.evaluateRoom(v1, emptyList())
        assertEquals(RoomCompatibilityStatus.STANDALONE, standalone.status)
        assertTrue(standalone.isCompatible)
        assertFalse(standalone.isDowngraded)
        assertEquals(OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES, standalone.activeFeatures)

        // Full match v1 (1.0) <-> v1 (1.0)
        val fullMatch = OfflineRoomNegotiator.evaluatePair(v1, v1)
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, fullMatch.status)
        assertEquals(1, fullMatch.effectiveVersion)
        assertTrue(fullMatch.restrictedFeatures.isEmpty())

        // Bidirectional v1 (1.0) <-> pre-versioning v1
        val v1SeeingPre = OfflineRoomNegotiator.evaluatePair(v1, v1PreVersioning)
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, v1SeeingPre.status)
        assertTrue(v1SeeingPre.isCompatible)
        assertTrue(v1SeeingPre.isDowngraded)
        assertEquals(1, v1SeeingPre.effectiveVersion)
        assertFalse(v1SeeingPre.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
        assertFalse(v1SeeingPre.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))
        assertTrue(v1SeeingPre.supports(OfflineRoomFeature.CORE_PLAYBACK))
        assertEquals(
            setOf(OfflineRoomFeature.ONLINE_STREAM_SYNC, OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC),
            v1SeeingPre.restrictedFeatures,
        )

        val preSeeingV1 = OfflineRoomNegotiator.evaluatePair(v1PreVersioning, v1)
        assertEquals(RoomCompatibilityStatus.FULL_MATCH, preSeeingV1.status)
        assertTrue(preSeeingV1.isCompatible)
        assertEquals(1, preSeeingV1.effectiveVersion)
        assertTrue(preSeeingV1.restrictedFeatures.isEmpty())
        assertEquals(OfflineRoomVersion.LEGACY_PRE_VERSIONING_FEATURES, preSeeingV1.activeFeatures)

        // v1 (1.0) <-> future v2 (minCompat=1) with preserved v1 features & deprecated feature test
        val v2WithAllV1 = OfflineRoomCapabilities(
            roomVersion = 2,
            minCompatibleVersion = 1,
            compatibilityTag = "or2-compat1",
            supportedFeatures = OfflineRoomFeature.entries.toSet(),
        )
        val v1SeeingV2 = OfflineRoomNegotiator.evaluatePair(v1, v2WithAllV1)
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, v1SeeingV2.status)
        assertEquals(1, v1SeeingV2.effectiveVersion)
        assertTrue(v1SeeingV2.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
        assertTrue(v1SeeingV2.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))

        val v2DeprecatedDj = OfflineRoomCapabilities(
            roomVersion = 2,
            minCompatibleVersion = 1,
            compatibilityTag = "or2-compat1",
            supportedFeatures = OfflineRoomFeature.entries.toSet() - OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC,
        )
        val v1SeeingV2Deprecated = OfflineRoomNegotiator.evaluatePair(v1, v2DeprecatedDj)
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, v1SeeingV2Deprecated.status)
        assertTrue(v1SeeingV2Deprecated.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
        assertFalse(v1SeeingV2Deprecated.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))
        assertEquals(setOf(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC), v1SeeingV2Deprecated.restrictedFeatures)

        // Future v2 <-> v3 (minCompat=2) compatibility
        val v3WithAllV2 = OfflineRoomCapabilities(
            roomVersion = 3,
            minCompatibleVersion = 2,
            compatibilityTag = "or3-compat2",
            supportedFeatures = OfflineRoomFeature.entries.toSet(),
        )
        val v2SeeingV3 = OfflineRoomNegotiator.evaluatePair(v2WithAllV1, v3WithAllV2)
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, v2SeeingV3.status)
        assertEquals(2, v2SeeingV3.effectiveVersion)

        // Incompatibility reasons
        val v2Strict = OfflineRoomCapabilities(
            roomVersion = 2,
            minCompatibleVersion = 2,
            compatibilityTag = "or2-compat2",
            supportedFeatures = OfflineRoomFeature.entries.toSet(),
        )
        val localTooOld = OfflineRoomNegotiator.evaluatePair(v1, v2Strict)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, localTooOld.status)
        assertFalse(localTooOld.isCompatible)
        assertEquals(RoomIncompatibilityReason.LOCAL_TOO_OLD, localTooOld.incompatibilityReason)
        assertEquals(2, localTooOld.incompatiblePeerVersion)
        assertEquals(2, localTooOld.incompatiblePeerMinVersion)

        val remoteTooOld = OfflineRoomNegotiator.evaluatePair(v2Strict, v1)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, remoteTooOld.status)
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD, remoteTooOld.incompatibilityReason)

        val missingCoreRemote = v1.copy(supportedFeatures = v1.supportedFeatures - OfflineRoomFeature.CORE_PLAYBACK)
        val missingCore = OfflineRoomNegotiator.evaluatePair(v1, missingCoreRemote)
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, missingCore.status)
        assertEquals(RoomIncompatibilityReason.MISSING_CORE_FEATURE, missingCore.incompatibilityReason)

        // applyHostRoomRestriction downgrades v1 guest when host restricts room features
        val restrictedByHost = OfflineRoomNegotiator.applyHostRoomRestriction(
            local = v1,
            host = v1,
            roomEffectiveVersion = 1,
            roomActiveFeatureCodes = OfflineRoomFeature.encodeWireCodes(OfflineRoomVersion.LEGACY_PRE_VERSIONING_FEATURES),
        )
        assertEquals(RoomCompatibilityStatus.COMPATIBILITY_MODE, restrictedByHost.status)
        assertEquals(1, restrictedByHost.effectiveVersion)
        assertFalse(restrictedByHost.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))
        assertFalse(restrictedByHost.supports(OfflineRoomFeature.ROOM_DJ_SETTINGS_SYNC))

        // applyHostRoomRestriction rejects when roomEffectiveVersion < local.minCompatibleVersion
        val restrictedBelowLocalMin = OfflineRoomNegotiator.applyHostRoomRestriction(
            local = v3WithAllV2, // roomVersion=3, minCompatibleVersion=2
            host = OfflineRoomCapabilities(
                roomVersion = 3,
                minCompatibleVersion = 1,
                compatibilityTag = "or3-compat1",
                supportedFeatures = OfflineRoomFeature.entries.toSet(),
            ),
            roomEffectiveVersion = 1,
            roomActiveFeatureCodes = OfflineRoomFeature.encodeWireCodes(OfflineRoomFeature.defaultFeaturesForVersion(1)),
        )
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, restrictedBelowLocalMin.status)
        assertFalse(restrictedBelowLocalMin.isCompatible)
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD, restrictedBelowLocalMin.incompatibilityReason)
        assertEquals(1, restrictedBelowLocalMin.incompatiblePeerVersion)
        assertEquals(1, restrictedBelowLocalMin.incompatiblePeerMinVersion)

        // evaluateRoom rejects mixed peers when effectiveVersion < peer.minCompatibleVersion
        val hostV3Compat1 = OfflineRoomCapabilities(
            roomVersion = 3,
            minCompatibleVersion = 1,
            compatibilityTag = "or3-compat1",
            supportedFeatures = OfflineRoomFeature.entries.toSet(),
        )
        val guestAV3Compat2 = OfflineRoomCapabilities(
            roomVersion = 3,
            minCompatibleVersion = 2,
            compatibilityTag = "or3-compat2",
            supportedFeatures = OfflineRoomFeature.entries.toSet(),
        )
        val guestBV1Compat1 = OfflineRoomVersion.legacyCapabilities(1)
        val mixedRoomCompat = OfflineRoomNegotiator.evaluateRoom(
            hostV3Compat1,
            listOf(guestAV3Compat2, guestBV1Compat1),
        )
        assertEquals(RoomCompatibilityStatus.INCOMPATIBLE, mixedRoomCompat.status)
        assertFalse(mixedRoomCompat.isCompatible)
        assertEquals(RoomIncompatibilityReason.REMOTE_TOO_OLD, mixedRoomCompat.incompatibilityReason)
        assertEquals(1, mixedRoomCompat.incompatiblePeerVersion)
        assertEquals(2, mixedRoomCompat.incompatiblePeerMinVersion)
    }

    @Test
    fun v1AndV2PingPongRoomCompatibilitySyncAndInviteUriBackwardsCompatibility() {
        // Legacy v1 PING/PONG without v2 optional fields decodes cleanly
        val legacyPingJson = """
            {"type":"PING","protocolVersion":1,"seq":1,"clientSendMonoMs":100}
        """.trimIndent()
        val decodedLegacyPing = SyncProtocolCodec.decode(legacyPingJson) as SyncMessage.Ping
        assertEquals(1, decodedLegacyPing.protocolVersion)
        assertNull(decodedLegacyPing.minCompatibleVersion)
        assertNull(decodedLegacyPing.compatibilityTag)
        assertNull(decodedLegacyPing.supportedFeatures)

        // Pre-versioning PING/PONG without metadata resolves via assumeLegacyUnversionedWhenMissingMetadata
        val preVersioningCaps = OfflineRoomVersion.resolvePeerCapabilities(
            roomVersion = decodedLegacyPing.protocolVersion,
            minCompatibleVersion = decodedLegacyPing.minCompatibleVersion,
            compatibilityTag = decodedLegacyPing.compatibilityTag,
            supportedFeatureCodes = decodedLegacyPing.supportedFeatures,
            assumeLegacyUnversionedWhenMissingMetadata = true,
        )
        assertEquals(OfflineRoomVersion.legacyPreVersioningCapabilities(), preVersioningCaps)

        val discoveryV1Caps = OfflineRoomVersion.resolvePeerCapabilities(
            roomVersion = 1,
            minCompatibleVersion = null,
            compatibilityTag = null,
            supportedFeatureCodes = null,
            assumeLegacyUnversionedWhenMissingMetadata = false,
        )
        assertEquals(OfflineRoomVersion.legacyCapabilities(1), discoveryV1Caps)

        val compatSync = SyncMessage.RoomCompatibilitySync(
            seq = 42L,
            hostVersion = 1,
            hostMinCompatibleVersion = 1,
            hostCompatibilityTag = "or1-compat1",
            effectiveVersion = 1,
            activeFeatures = listOf("core", "queue", "sched_trans", "guest_act"),
        )
        val encodedSync = SyncProtocolCodec.encode(compatSync)
        assertTrue(encodedSync.contains("\"type\":\"ROOM_COMPATIBILITY_SYNC\""))
        assertEquals(compatSync, SyncProtocolCodec.decode(encodedSync))

        // Extended Ping/Pong round-trip
        val extPing = SyncMessage.Ping(
            seq = 5L,
            clientSendMonoMs = 200L,
            minCompatibleVersion = 1,
            compatibilityTag = "or1-compat1",
            supportedFeatures = listOf("core", "online"),
            offlineMode = false,
            networkAvailable = true,
        )
        assertEquals(extPing, SyncProtocolCodec.decode(SyncProtocolCodec.encode(extPing)))

        val extPong = SyncMessage.Pong(
            seq = 5L,
            clientSendMonoMs = 200L,
            hostRecvMonoMs = 300L,
            hostSendMonoMs = 305L,
            minCompatibleVersion = 1,
            compatibilityTag = "or1-compat1",
            supportedFeatures = listOf("core", "online"),
            negotiatedVersion = 1,
            negotiatedFeatures = listOf("core", "online"),
            incompatibleReason = null,
        )
        assertEquals(extPong, SyncProtocolCodec.decode(SyncProtocolCodec.encode(extPong)))

        // Legacy invite URI missing v and compat defaults to v1
        val legacyInvite = SyncInvitePayload.fromUri(
            "yawave-sync://v1?room=r-old&platform=android&mode=LAN_BONJOUR&ip=192.168.1.5&port=8080&token=t1",
        )
        assertEquals(1, legacyInvite.protocolVersion)
        assertEquals(1, legacyInvite.minCompatibleVersion)
        assertEquals("or1-compat1", legacyInvite.compatibilityTag)
        assertEquals(OfflineRoomVersion.legacyCapabilities(1), legacyInvite.toHostCapabilities())

        // Invite URI with v=1 and no compat resolves to v1
        val explicitV1Invite = SyncInvitePayload.fromUri(
            "yawave-sync://v1?v=1&room=r-v1&platform=ios&mode=BLE_ONLY&token=t2",
        )
        assertEquals(1, explicitV1Invite.protocolVersion)
        assertEquals(1, explicitV1Invite.minCompatibleVersion)
        assertEquals("or1-compat1", explicitV1Invite.compatibilityTag)

        // V2 invite round-trip preserves minv and compat
        val v2Invite = SyncInvitePayload(
            protocolVersion = 2,
            roomId = "r-v2",
            hostPlatform = "android",
            transportMode = InviteTransportMode.BLE_ONLY,
            sessionToken = "t3",
            minCompatibleVersion = 2,
            compatibilityTag = "or2-compat2",
        )
        val uri = v2Invite.toUri()
        assertTrue(uri.contains("minv=2"))
        assertTrue(uri.contains("compat=or2-compat2"))
        assertEquals(v2Invite, SyncInvitePayload.fromUri(uri))
        assertEquals(2, v2Invite.toHostCapabilities().minCompatibleVersion)
    }
}
