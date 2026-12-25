package com.yawave.app.sync.protocol

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class OfflineRoomFeature(
    val wireCode: String,
    val introducedInVersion: Int,
) {
    CORE_PLAYBACK("core", 1),
    QUEUE_SYNC("queue", 1),
    SCHEDULED_TRANSITIONS("sched_trans", 1),
    GUEST_ACTIONS("guest_act", 1),
    ONLINE_STREAM_SYNC("online", 1),
    ROOM_DJ_SETTINGS_SYNC("dj_sync", 1),
    ;

    companion object {
        private val byWireCode: Map<String, OfflineRoomFeature> = entries.associateBy { it.wireCode }

        fun fromWireCode(code: String): OfflineRoomFeature? = byWireCode[code]

        fun defaultFeaturesForVersion(version: Int): Set<OfflineRoomFeature> {
            if (version < 1) return emptySet()
            return entries.filterTo(LinkedHashSet()) { it.introducedInVersion <= version }
        }

        fun encodeWireCodes(features: Set<OfflineRoomFeature>): List<String> =
            entries.filter { it in features }.map { it.wireCode }

        fun decodeWireCodes(codes: Collection<String>): Set<OfflineRoomFeature> =
            codes.mapNotNullTo(LinkedHashSet()) { fromWireCode(it) }
    }
}

@Immutable
@Serializable
data class OfflineRoomCapabilities(
    val roomVersion: Int = OfflineRoomVersion.CURRENT_VERSION,
    val minCompatibleVersion: Int = OfflineRoomVersion.MIN_COMPATIBLE_VERSION,
    val compatibilityTag: String = OfflineRoomVersion.COMPATIBILITY_TAG,
    val supportedFeatures: Set<OfflineRoomFeature> = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES,
) {
    fun wireFeatureCodes(): List<String> = OfflineRoomFeature.encodeWireCodes(supportedFeatures)
}

object OfflineRoomVersion {
    const val CURRENT_VERSION: Int = 1
    const val MIN_COMPATIBLE_VERSION: Int = 1
    const val LEGACY_V1_VERSION: Int = 1
    const val VERSION_NAME: String = "1.0"
    const val COMPATIBILITY_TAG: String = "or1-compat1"

    val LEGACY_PRE_VERSIONING_FEATURES: Set<OfflineRoomFeature> = setOf(
        OfflineRoomFeature.CORE_PLAYBACK,
        OfflineRoomFeature.QUEUE_SYNC,
        OfflineRoomFeature.SCHEDULED_TRANSITIONS,
        OfflineRoomFeature.GUEST_ACTIONS,
    )

    val LOCAL_SUPPORTED_FEATURES: Set<OfflineRoomFeature> =
        OfflineRoomFeature.entries.filterTo(LinkedHashSet()) { it != OfflineRoomFeature.SCHEDULED_TRANSITIONS }
    val LOCAL_CAPABILITIES: OfflineRoomCapabilities = OfflineRoomCapabilities()

    private val COMPATIBILITY_TAG_REGEX = Regex("^or(\\d+)-compat(\\d+)$", RegexOption.IGNORE_CASE)

    fun formatCompatibilityTag(roomVersion: Int, minCompatibleVersion: Int): String {
        val ver = roomVersion.coerceAtLeast(LEGACY_V1_VERSION)
        val minVer = minCompatibleVersion.coerceIn(LEGACY_V1_VERSION, ver)
        return "or$ver-compat$minVer"
    }

    fun parseCompatibilityTag(tag: String?): Pair<Int, Int>? {
        val trimmed = tag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = COMPATIBILITY_TAG_REGEX.matchEntire(trimmed) ?: return null
        val roomVer = match.groupValues[1].toIntOrNull() ?: return null
        val minCompatVer = match.groupValues[2].toIntOrNull() ?: return null
        if (roomVer < LEGACY_V1_VERSION || minCompatVer < LEGACY_V1_VERSION || minCompatVer > roomVer) {
            return null
        }
        return roomVer to minCompatVer
    }

    fun legacyCapabilities(protocolVersion: Int = LEGACY_V1_VERSION): OfflineRoomCapabilities {
        val ver = protocolVersion.coerceAtLeast(LEGACY_V1_VERSION)
        return OfflineRoomCapabilities(
            roomVersion = ver,
            minCompatibleVersion = LEGACY_V1_VERSION,
            compatibilityTag = formatCompatibilityTag(ver, LEGACY_V1_VERSION),
            supportedFeatures = OfflineRoomFeature.defaultFeaturesForVersion(ver),
        )
    }

    fun legacyPreVersioningCapabilities(): OfflineRoomCapabilities =
        OfflineRoomCapabilities(
            roomVersion = LEGACY_V1_VERSION,
            minCompatibleVersion = LEGACY_V1_VERSION,
            compatibilityTag = formatCompatibilityTag(LEGACY_V1_VERSION, LEGACY_V1_VERSION),
            supportedFeatures = LEGACY_PRE_VERSIONING_FEATURES,
        )

    fun resolvePeerCapabilities(
        roomVersion: Int?,
        minCompatibleVersion: Int? = null,
        compatibilityTag: String? = null,
        supportedFeatureCodes: Collection<String>? = null,
        assumeLegacyUnversionedWhenMissingMetadata: Boolean = false,
    ): OfflineRoomCapabilities {
        val parsedTag = parseCompatibilityTag(compatibilityTag)
        val resolvedVer = roomVersion?.takeIf { it >= LEGACY_V1_VERSION }
            ?: parsedTag?.first
            ?: LEGACY_V1_VERSION
        val resolvedMin = (
            minCompatibleVersion?.takeIf { it >= LEGACY_V1_VERSION }
                ?: parsedTag?.second
                ?: LEGACY_V1_VERSION
            ).coerceAtMost(resolvedVer)
        val resolvedTag = compatibilityTag?.trim()?.takeIf { parseCompatibilityTag(it) != null }
            ?: formatCompatibilityTag(resolvedVer, resolvedMin)
        val resolvedFeatures = when {
            supportedFeatureCodes != null -> OfflineRoomFeature.decodeWireCodes(supportedFeatureCodes)
            assumeLegacyUnversionedWhenMissingMetadata &&
                minCompatibleVersion == null &&
                compatibilityTag == null &&
                resolvedVer == LEGACY_V1_VERSION -> LEGACY_PRE_VERSIONING_FEATURES
            else -> OfflineRoomFeature.defaultFeaturesForVersion(resolvedVer)
        }
        return OfflineRoomCapabilities(
            roomVersion = resolvedVer,
            minCompatibleVersion = resolvedMin,
            compatibilityTag = resolvedTag,
            supportedFeatures = resolvedFeatures,
        )
    }
}

enum class RoomIncompatibilityReason {
    LOCAL_TOO_OLD,
    REMOTE_TOO_OLD,
    MISSING_CORE_FEATURE,
}

enum class RoomCompatibilityStatus {
    STANDALONE,
    FULL_MATCH,
    COMPATIBILITY_MODE,
    INCOMPATIBLE,
}

@Immutable
data class RoomNegotiatedCompatibility(
    val localVersion: Int = OfflineRoomVersion.CURRENT_VERSION,
    val localMinCompatibleVersion: Int = OfflineRoomVersion.MIN_COMPATIBLE_VERSION,
    val localCompatibilityTag: String = OfflineRoomVersion.COMPATIBILITY_TAG,
    val effectiveVersion: Int = OfflineRoomVersion.CURRENT_VERSION,
    val remoteMinVersion: Int? = null,
    val remoteMaxVersion: Int? = null,
    val remoteCompatibilityTag: String? = null,
    val activeFeatures: Set<OfflineRoomFeature> = OfflineRoomVersion.LOCAL_SUPPORTED_FEATURES,
    val restrictedFeatures: Set<OfflineRoomFeature> = emptySet(),
    val status: RoomCompatibilityStatus = RoomCompatibilityStatus.STANDALONE,
    val incompatibilityReason: RoomIncompatibilityReason? = null,
    val incompatiblePeerVersion: Int? = null,
    val incompatiblePeerMinVersion: Int? = null,
) {
    val isCompatible: Boolean
        get() = status != RoomCompatibilityStatus.INCOMPATIBLE

    val isDowngraded: Boolean
        get() = status == RoomCompatibilityStatus.COMPATIBILITY_MODE

    fun supports(feature: OfflineRoomFeature): Boolean =
        isCompatible && feature in activeFeatures
}

object OfflineRoomNegotiator {
    fun evaluatePair(
        local: OfflineRoomCapabilities,
        remote: OfflineRoomCapabilities,
    ): RoomNegotiatedCompatibility = evaluateRoom(local, listOf(remote))

    fun evaluateRoom(
        local: OfflineRoomCapabilities,
        peers: Collection<OfflineRoomCapabilities>,
    ): RoomNegotiatedCompatibility {
        if (peers.isEmpty()) {
            return RoomNegotiatedCompatibility(
                localVersion = local.roomVersion,
                localMinCompatibleVersion = local.minCompatibleVersion,
                localCompatibilityTag = local.compatibilityTag,
                effectiveVersion = local.roomVersion,
                remoteMinVersion = null,
                remoteMaxVersion = null,
                remoteCompatibilityTag = null,
                activeFeatures = local.supportedFeatures,
                restrictedFeatures = emptySet(),
                status = RoomCompatibilityStatus.STANDALONE,
            )
        }

        val remoteMinVer = peers.minOf { it.roomVersion }
        val remoteMaxVer = peers.maxOf { it.roomVersion }
        val distinctTags = peers.map { it.compatibilityTag }.distinct()
        val remoteTag = if (distinctTags.size == 1) {
            distinctTags.first()
        } else {
            peers.minBy { it.roomVersion }.compatibilityTag
        }

        val localTooOldPeer = peers.firstOrNull { local.roomVersion < it.minCompatibleVersion }
        if (localTooOldPeer != null) {
            return RoomNegotiatedCompatibility(
                localVersion = local.roomVersion,
                localMinCompatibleVersion = local.minCompatibleVersion,
                localCompatibilityTag = local.compatibilityTag,
                effectiveVersion = minOf(local.roomVersion, localTooOldPeer.roomVersion),
                remoteMinVersion = remoteMinVer,
                remoteMaxVersion = remoteMaxVer,
                remoteCompatibilityTag = localTooOldPeer.compatibilityTag,
                activeFeatures = emptySet(),
                restrictedFeatures = local.supportedFeatures,
                status = RoomCompatibilityStatus.INCOMPATIBLE,
                incompatibilityReason = RoomIncompatibilityReason.LOCAL_TOO_OLD,
                incompatiblePeerVersion = localTooOldPeer.roomVersion,
                incompatiblePeerMinVersion = localTooOldPeer.minCompatibleVersion,
            )
        }

        val remoteTooOldPeer = peers.firstOrNull { it.roomVersion < local.minCompatibleVersion }
        if (remoteTooOldPeer != null) {
            return RoomNegotiatedCompatibility(
                localVersion = local.roomVersion,
                localMinCompatibleVersion = local.minCompatibleVersion,
                localCompatibilityTag = local.compatibilityTag,
                effectiveVersion = minOf(local.roomVersion, remoteTooOldPeer.roomVersion),
                remoteMinVersion = remoteMinVer,
                remoteMaxVersion = remoteMaxVer,
                remoteCompatibilityTag = remoteTooOldPeer.compatibilityTag,
                activeFeatures = emptySet(),
                restrictedFeatures = local.supportedFeatures,
                status = RoomCompatibilityStatus.INCOMPATIBLE,
                incompatibilityReason = RoomIncompatibilityReason.REMOTE_TOO_OLD,
                incompatiblePeerVersion = remoteTooOldPeer.roomVersion,
                incompatiblePeerMinVersion = remoteTooOldPeer.minCompatibleVersion,
            )
        }

        val effectiveVersion = minOf(local.roomVersion, remoteMinVer)
        val incompatibleRestrictedPeer = peers.firstOrNull { effectiveVersion < it.minCompatibleVersion }
        if (incompatibleRestrictedPeer != null) {
            return RoomNegotiatedCompatibility(
                localVersion = local.roomVersion,
                localMinCompatibleVersion = local.minCompatibleVersion,
                localCompatibilityTag = local.compatibilityTag,
                effectiveVersion = effectiveVersion,
                remoteMinVersion = remoteMinVer,
                remoteMaxVersion = remoteMaxVer,
                remoteCompatibilityTag = incompatibleRestrictedPeer.compatibilityTag,
                activeFeatures = emptySet(),
                restrictedFeatures = local.supportedFeatures,
                status = RoomCompatibilityStatus.INCOMPATIBLE,
                incompatibilityReason = RoomIncompatibilityReason.REMOTE_TOO_OLD,
                incompatiblePeerVersion = effectiveVersion,
                incompatiblePeerMinVersion = incompatibleRestrictedPeer.minCompatibleVersion,
            )
        }
        var commonFeatures: Set<OfflineRoomFeature> = local.supportedFeatures
        for (peer in peers) {
            commonFeatures = commonFeatures intersect peer.supportedFeatures
        }
        commonFeatures = commonFeatures.filterTo(LinkedHashSet()) { it.introducedInVersion <= effectiveVersion }

        if (OfflineRoomFeature.CORE_PLAYBACK !in commonFeatures) {
            val missingCorePeer = peers.firstOrNull { OfflineRoomFeature.CORE_PLAYBACK !in it.supportedFeatures }
            return RoomNegotiatedCompatibility(
                localVersion = local.roomVersion,
                localMinCompatibleVersion = local.minCompatibleVersion,
                localCompatibilityTag = local.compatibilityTag,
                effectiveVersion = effectiveVersion,
                remoteMinVersion = remoteMinVer,
                remoteMaxVersion = remoteMaxVer,
                remoteCompatibilityTag = remoteTag,
                activeFeatures = emptySet(),
                restrictedFeatures = local.supportedFeatures,
                status = RoomCompatibilityStatus.INCOMPATIBLE,
                incompatibilityReason = RoomIncompatibilityReason.MISSING_CORE_FEATURE,
                incompatiblePeerVersion = missingCorePeer?.roomVersion,
                incompatiblePeerMinVersion = missingCorePeer?.minCompatibleVersion,
            )
        }

        val restrictedFeatures = local.supportedFeatures - commonFeatures
        val status = if (
            effectiveVersion < local.roomVersion ||
            restrictedFeatures.isNotEmpty() ||
            peers.any { it.roomVersion != local.roomVersion }
        ) {
            RoomCompatibilityStatus.COMPATIBILITY_MODE
        } else {
            RoomCompatibilityStatus.FULL_MATCH
        }

        return RoomNegotiatedCompatibility(
            localVersion = local.roomVersion,
            localMinCompatibleVersion = local.minCompatibleVersion,
            localCompatibilityTag = local.compatibilityTag,
            effectiveVersion = effectiveVersion,
            remoteMinVersion = remoteMinVer,
            remoteMaxVersion = remoteMaxVer,
            remoteCompatibilityTag = remoteTag,
            activeFeatures = commonFeatures,
            restrictedFeatures = restrictedFeatures,
            status = status,
        )
    }

    fun applyHostRoomRestriction(
        local: OfflineRoomCapabilities,
        host: OfflineRoomCapabilities,
        roomEffectiveVersion: Int?,
        roomActiveFeatureCodes: Collection<String>?,
    ): RoomNegotiatedCompatibility {
        val pair = evaluatePair(local, host)
        if (!pair.isCompatible) return pair
        if (roomEffectiveVersion == null && roomActiveFeatureCodes == null) return pair

        val effVer = if (roomEffectiveVersion != null && roomEffectiveVersion >= OfflineRoomVersion.LEGACY_V1_VERSION) {
            minOf(pair.effectiveVersion, roomEffectiveVersion)
        } else {
            pair.effectiveVersion
        }
        if (effVer < local.minCompatibleVersion) {
            return pair.copy(
                effectiveVersion = effVer,
                activeFeatures = emptySet(),
                restrictedFeatures = local.supportedFeatures,
                status = RoomCompatibilityStatus.INCOMPATIBLE,
                incompatibilityReason = RoomIncompatibilityReason.REMOTE_TOO_OLD,
                incompatiblePeerVersion = effVer,
                incompatiblePeerMinVersion = host.minCompatibleVersion,
            )
        }
        val roomFeatures = if (roomActiveFeatureCodes != null) {
            OfflineRoomFeature.decodeWireCodes(roomActiveFeatureCodes)
        } else {
            OfflineRoomFeature.defaultFeaturesForVersion(effVer)
        }
        val active = (pair.activeFeatures intersect roomFeatures).filterTo(LinkedHashSet()) {
            it.introducedInVersion <= effVer
        }
        if (OfflineRoomFeature.CORE_PLAYBACK !in active) {
            return pair.copy(
                status = RoomCompatibilityStatus.INCOMPATIBLE,
                incompatibilityReason = RoomIncompatibilityReason.MISSING_CORE_FEATURE,
                activeFeatures = emptySet(),
                restrictedFeatures = local.supportedFeatures,
            )
        }
        val restricted = local.supportedFeatures - active
        val status = if (
            effVer < local.roomVersion ||
            restricted.isNotEmpty() ||
            host.roomVersion != local.roomVersion
        ) {
            RoomCompatibilityStatus.COMPATIBILITY_MODE
        } else {
            RoomCompatibilityStatus.FULL_MATCH
        }
        return pair.copy(
            effectiveVersion = effVer,
            activeFeatures = active,
            restrictedFeatures = restricted,
            status = status,
        )
    }
}
