@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.sync.discovery

import com.yawave.app.sync.transport.BlePacketFramer
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreBluetooth.CBATTErrorInvalidOffset
import platform.CoreBluetooth.CBATTErrorRequestNotSupported
import platform.CoreBluetooth.CBATTErrorSuccess
import platform.CoreBluetooth.CBATTRequest
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBAdvertisementDataManufacturerDataKey
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBAttributePermissionsReadEncryptionRequired
import platform.CoreBluetooth.CBAttributePermissionsReadable
import platform.CoreBluetooth.CBAttributePermissionsWriteable
import platform.CoreBluetooth.CBCentral
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCentralManagerScanOptionAllowDuplicatesKey
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyNotify
import platform.CoreBluetooth.CBCharacteristicPropertyRead
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBCharacteristicPropertyWriteWithoutResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationAllowedAlways
import platform.CoreBluetooth.CBManagerAuthorizationNotDetermined
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBMutableCharacteristic
import platform.CoreBluetooth.CBMutableService
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBPeripheralManagerDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSLock
import platform.Foundation.NSNumber
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.posix.memcpy

actual class PlatformBleLink actual constructor() : BleLinkAdapter {

    private val framer = BlePacketFramer()
    private val lifecycleMutex = Mutex()
    private val sendMutex = Mutex()
    private val bleQueue = dispatch_queue_create("com.yawave.app.sync.ble", null)

    private val _incomingGattPackets = MutableSharedFlow<BlePacket>(extraBufferCapacity = 256)
    actual override val incomingGattPackets: Flow<BlePacket> = _incomingGattPackets.asSharedFlow()

    private val _connectedPeerCount = MutableStateFlow(0)
    actual override val connectedPeerCount: StateFlow<Int> = _connectedPeerCount.asStateFlow()

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    actual override val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    @Volatile
    private var supportedFlag: Boolean = true
    actual override val isSupported: Boolean
        get() = supportedFlag

    private class HandshakeResult(val bytes: ByteArray?)

    // Host (Peripheral) state
    private val managerLock = NSLock()
    private val subscribedCentralsLock = NSLock()
    private val subscribedCentrals = LinkedHashMap<String, CBCentral>()
    private val peripheralStateWaiters = mutableListOf<CompletableDeferred<Long>>()

    private inline fun <T> withSubscribedCentralsLock(block: () -> T): T {
        subscribedCentralsLock.lock()
        return try {
            block()
        } finally {
            subscribedCentralsLock.unlock()
        }
    }
    @Volatile
    private var peripheralManager: CBPeripheralManager? = null
    @Volatile
    private var addServiceDeferred: CompletableDeferred<Result<Unit>>? = null
    @Volatile
    private var startAdvertisingDeferred: CompletableDeferred<Result<Unit>>? = null
    @Volatile
    private var readyToUpdateSubscribersDeferred: CompletableDeferred<Unit>? = null
    @Volatile
    private var serverTxChar: CBMutableCharacteristic? = null
    @Volatile
    private var handshakeBytes: ByteArray = ByteArray(0)
    @Volatile
    private var roomPreviewBytes: ByteArray = ByteArray(0)

    // Guest (Central) state
    private val previewReadMutex = Mutex()
    private val discoveredPeripherals = LinkedHashMap<String, CBPeripheral>()
    private val centralStateWaiters = mutableListOf<CompletableDeferred<Long>>()
    @Volatile
    private var centralManager: CBCentralManager? = null
    @Volatile
    private var proximityScanListener: ((BleDiscoveredPeer, CBPeripheral) -> Unit)? = null
    @Volatile
    private var proximityScanServiceUuid: String? = null
    @Volatile
    private var connectScanListener: ((BleDiscoveredPeer, CBPeripheral) -> Unit)? = null
    @Volatile
    private var targetServiceUuid: String = SYNC_BLE_SERVICE_UUID
    @Volatile
    private var connectedPeripheral: CBPeripheral? = null
    @Volatile
    private var clientRxChar: CBCharacteristic? = null
    @Volatile
    private var clientHandshakeChar: CBCharacteristic? = null
    @Volatile
    private var pendingConnectDeferred: CompletableDeferred<HandshakeResult>? = null
    @Volatile
    private var pendingWriteDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var previewPeripheral: CBPeripheral? = null
    @Volatile
    private var previewServiceUuid: String = SYNC_BLE_SERVICE_UUID
    @Volatile
    private var previewReadDeferred: CompletableDeferred<ByteArray?>? = null

    private val peripheralManagerDelegate = object : NSObject(), CBPeripheralManagerDelegateProtocol {
        override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) {
            val state = peripheral.state
            if (state == CBManagerStateUnsupported) {
                supportedFlag = false
            }
            if (isTerminalManagerState(state)) {
                val waiters = peripheralStateWaiters.toList()
                peripheralStateWaiters.clear()
                waiters.forEach { it.complete(state) }
            }
        }

        override fun peripheralManager(peripheral: CBPeripheralManager, didAddService: CBService, error: NSError?) {
            val result = if (error == null) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(error.localizedDescription))
            }
            addServiceDeferred?.complete(result)
        }

        override fun peripheralManagerDidStartAdvertising(peripheral: CBPeripheralManager, error: NSError?) {
            val result = if (error == null) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(error.localizedDescription))
            }
            startAdvertisingDeferred?.complete(result)
        }

        @ObjCSignatureOverride
        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            central: CBCentral,
            didSubscribeToCharacteristic: CBCharacteristic,
        ) {
            val peerId = central.identifier.UUIDString
            withSubscribedCentralsLock {
                subscribedCentrals[peerId] = central
                _connectedPeerCount.value = subscribedCentrals.size
                _connectedPeerIds.value = subscribedCentrals.keys.toSet()
            }
        }

        @ObjCSignatureOverride
        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            central: CBCentral,
            didUnsubscribeFromCharacteristic: CBCharacteristic,
        ) {
            val peerId = central.identifier.UUIDString
            framer.clearPeer(peerId)
            withSubscribedCentralsLock {
                subscribedCentrals.remove(peerId)
                _connectedPeerCount.value = subscribedCentrals.size
                _connectedPeerIds.value = subscribedCentrals.keys.toSet()
            }
        }

        override fun peripheralManager(peripheral: CBPeripheralManager, didReceiveReadRequest: CBATTRequest) {
            val reqUuid = didReceiveReadRequest.characteristic.UUID.UUIDString
            val payload = when {
                reqUuid.equals(SYNC_BLE_HANDSHAKE_CHAR_UUID, ignoreCase = true) -> handshakeBytes
                reqUuid.equals(SYNC_BLE_ROOM_INFO_CHAR_UUID, ignoreCase = true) -> roomPreviewBytes
                else -> {
                    peripheral.respondToRequest(didReceiveReadRequest, withResult = CBATTErrorRequestNotSupported)
                    return
                }
            }
            val offset = didReceiveReadRequest.offset.toInt()
            if (offset < 0 || offset > payload.size) {
                peripheral.respondToRequest(didReceiveReadRequest, withResult = CBATTErrorInvalidOffset)
                return
            }
            val slice = payload.copyOfRange(offset, payload.size)
            didReceiveReadRequest.value = slice.toNSData()
            peripheral.respondToRequest(didReceiveReadRequest, withResult = CBATTErrorSuccess)
        }

        override fun peripheralManager(peripheral: CBPeripheralManager, didReceiveWriteRequests: List<*>) {
            var firstRequest: CBATTRequest? = null
            for (item in didReceiveWriteRequests) {
                val req = item as? CBATTRequest ?: continue
                if (firstRequest == null) {
                    firstRequest = req
                }
                if (req.characteristic.UUID.UUIDString.equals(SYNC_BLE_RX_CHAR_UUID, ignoreCase = true)) {
                    val peerId = req.central.identifier.UUIDString
                    val chunk = req.value?.toByteArray() ?: ByteArray(0)
                    framer.feed(peerId, chunk).forEach { frame ->
                        _incomingGattPackets.tryEmit(BlePacket(senderPeerId = peerId, bytes = frame))
                    }
                }
            }
            firstRequest?.let { req ->
                peripheral.respondToRequest(req, withResult = CBATTErrorSuccess)
            }
        }

        override fun peripheralManagerIsReadyToUpdateSubscribers(peripheral: CBPeripheralManager) {
            readyToUpdateSubscribersDeferred?.complete(Unit)
        }
    }

    private val peripheralClientDelegate = object : NSObject(), CBPeripheralDelegateProtocol {
        override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
            if (didDiscoverServices != null) {
                pendingConnectDeferred?.completeExceptionally(
                    IllegalStateException(didDiscoverServices.localizedDescription),
                )
                return
            }
            val matchingService = peripheral.services
                ?.mapNotNull { it as? CBService }
                ?.firstOrNull { it.UUID.UUIDString.equals(targetServiceUuid, ignoreCase = true) }
            if (matchingService == null) {
                pendingConnectDeferred?.completeExceptionally(
                    IllegalStateException("BLE sync service not found on peripheral"),
                )
                return
            }
            val charUuids = listOf(
                CBUUID.UUIDWithString(SYNC_BLE_TX_CHAR_UUID),
                CBUUID.UUIDWithString(SYNC_BLE_RX_CHAR_UUID),
                CBUUID.UUIDWithString(SYNC_BLE_HANDSHAKE_CHAR_UUID),
            )
            peripheral.discoverCharacteristics(charUuids, forService = matchingService)
        }

        override fun peripheral(
            peripheral: CBPeripheral,
            didDiscoverCharacteristicsForService: CBService,
            error: NSError?,
        ) {
            if (error != null) {
                pendingConnectDeferred?.completeExceptionally(IllegalStateException(error.localizedDescription))
                return
            }
            val chars = didDiscoverCharacteristicsForService.characteristics?.mapNotNull { it as? CBCharacteristic }.orEmpty()
            val txChar = chars.firstOrNull { it.UUID.UUIDString.equals(SYNC_BLE_TX_CHAR_UUID, ignoreCase = true) }
            val rxChar = chars.firstOrNull { it.UUID.UUIDString.equals(SYNC_BLE_RX_CHAR_UUID, ignoreCase = true) }
            val hsChar = chars.firstOrNull { it.UUID.UUIDString.equals(SYNC_BLE_HANDSHAKE_CHAR_UUID, ignoreCase = true) }
            if (txChar == null || rxChar == null) {
                pendingConnectDeferred?.completeExceptionally(
                    IllegalStateException("Required BLE sync characteristics missing"),
                )
                return
            }
            clientRxChar = rxChar
            clientHandshakeChar = hsChar
            peripheral.setNotifyValue(true, forCharacteristic = txChar)
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateNotificationStateForCharacteristic: CBCharacteristic,
            error: NSError?,
        ) {
            if (error != null) {
                pendingConnectDeferred?.completeExceptionally(IllegalStateException(error.localizedDescription))
                return
            }
            val hsChar = clientHandshakeChar
            if (hsChar != null) {
                peripheral.readValueForCharacteristic(hsChar)
            } else {
                _connectedPeerCount.value = 1
                _connectedPeerIds.value = setOf(HOST_PEER_ID)
                pendingConnectDeferred?.complete(HandshakeResult(null))
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateValueForCharacteristic: CBCharacteristic,
            error: NSError?,
        ) {
            val uuid = didUpdateValueForCharacteristic.UUID.UUIDString
            if (uuid.equals(SYNC_BLE_HANDSHAKE_CHAR_UUID, ignoreCase = true)) {
                _connectedPeerCount.value = 1
                _connectedPeerIds.value = setOf(HOST_PEER_ID)
                if (error != null) {
                    pendingConnectDeferred?.complete(HandshakeResult(null))
                } else {
                    pendingConnectDeferred?.complete(HandshakeResult(didUpdateValueForCharacteristic.value?.toByteArray()))
                }
                return
            }
            if (uuid.equals(SYNC_BLE_TX_CHAR_UUID, ignoreCase = true) && error == null) {
                val chunk = didUpdateValueForCharacteristic.value?.toByteArray() ?: return
                framer.feed(HOST_PEER_ID, chunk).forEach { frame ->
                    _incomingGattPackets.tryEmit(BlePacket(senderPeerId = HOST_PEER_ID, bytes = frame))
                }
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didWriteValueForCharacteristic: CBCharacteristic,
            error: NSError?,
        ) {
            pendingWriteDeferred?.complete(error == null)
        }
    }

    private val previewPeripheralDelegate = object : NSObject(), CBPeripheralDelegateProtocol {
        override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
            if (didDiscoverServices != null) {
                previewReadDeferred?.complete(null)
                return
            }
            val matchingService = peripheral.services
                ?.mapNotNull { it as? CBService }
                ?.firstOrNull { it.UUID.UUIDString.equals(previewServiceUuid, ignoreCase = true) }
            if (matchingService == null) {
                previewReadDeferred?.complete(null)
                return
            }
            peripheral.discoverCharacteristics(
                listOf(CBUUID.UUIDWithString(SYNC_BLE_ROOM_INFO_CHAR_UUID)),
                forService = matchingService,
            )
        }

        override fun peripheral(
            peripheral: CBPeripheral,
            didDiscoverCharacteristicsForService: CBService,
            error: NSError?,
        ) {
            if (error != null) {
                previewReadDeferred?.complete(null)
                return
            }
            val chars = didDiscoverCharacteristicsForService.characteristics?.mapNotNull { it as? CBCharacteristic }.orEmpty()
            val infoChar = chars.firstOrNull { it.UUID.UUIDString.equals(SYNC_BLE_ROOM_INFO_CHAR_UUID, ignoreCase = true) }
            if (infoChar == null) {
                previewReadDeferred?.complete(null)
                return
            }
            peripheral.readValueForCharacteristic(infoChar)
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateValueForCharacteristic: CBCharacteristic,
            error: NSError?,
        ) {
            if (!didUpdateValueForCharacteristic.UUID.UUIDString.equals(SYNC_BLE_ROOM_INFO_CHAR_UUID, ignoreCase = true)) {
                return
            }
            if (error != null) {
                previewReadDeferred?.complete(null)
            } else {
                previewReadDeferred?.complete(didUpdateValueForCharacteristic.value?.toByteArray())
            }
        }
    }

    private val centralManagerDelegate = object : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) {
            val state = central.state
            if (state == CBManagerStateUnsupported) {
                supportedFlag = false
            }
            if (isTerminalManagerState(state)) {
                val waiters = centralStateWaiters.toList()
                centralStateWaiters.clear()
                waiters.forEach { it.complete(state) }
            }
        }

        override fun centralManager(
            central: CBCentralManager,
            didDiscoverPeripheral: CBPeripheral,
            advertisementData: Map<Any?, *>,
            RSSI: NSNumber,
        ) {
            val peerId = didDiscoverPeripheral.identifier.UUIDString
            discoveredPeripherals[peerId] = didDiscoverPeripheral
            val rssiDbm = RSSI.intValue.takeIf { it != 127 && it < 0 }
            val advName = advertisementData[CBAdvertisementDataLocalNameKey] as? String
                ?: didDiscoverPeripheral.name
            val mfgBytes = (advertisementData[CBAdvertisementDataManufacturerDataKey] as? NSData)?.toByteArray()
            val serviceData = if (mfgBytes != null && mfgBytes.size >= 2 &&
                mfgBytes[0] == 0x57.toByte() && mfgBytes[1] == 0x79.toByte()
            ) {
                mfgBytes.copyOfRange(2, mfgBytes.size)
            } else {
                null
            }
            val peer = BleDiscoveredPeer(
                peerId = peerId,
                name = advName,
                handshakePayload = null,
                rssiDbm = rssiDbm,
                serviceData = serviceData,
            )
            proximityScanListener?.invoke(peer, didDiscoverPeripheral)
            connectScanListener?.invoke(peer, didDiscoverPeripheral)
        }

        override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
            if (didConnectPeripheral === previewPeripheral) {
                didConnectPeripheral.delegate = previewPeripheralDelegate
                didConnectPeripheral.discoverServices(listOf(CBUUID.UUIDWithString(previewServiceUuid)))
                return
            }
            didConnectPeripheral.delegate = peripheralClientDelegate
            didConnectPeripheral.discoverServices(listOf(CBUUID.UUIDWithString(targetServiceUuid)))
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didFailToConnectPeripheral: CBPeripheral,
            error: NSError?,
        ) {
            if (didFailToConnectPeripheral === previewPeripheral) {
                previewReadDeferred?.complete(null)
                return
            }
            _connectedPeerCount.value = 0
            _connectedPeerIds.value = emptySet()
            pendingConnectDeferred?.completeExceptionally(
                IllegalStateException(error?.localizedDescription ?: "Failed to connect to BLE peripheral"),
            )
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didDisconnectPeripheral: CBPeripheral,
            error: NSError?,
        ) {
            if (didDisconnectPeripheral === previewPeripheral) {
                previewReadDeferred?.complete(null)
                return
            }
            framer.clearPeer(HOST_PEER_ID)
            if (connectedPeripheral === didDisconnectPeripheral) {
                connectedPeripheral = null
                clientRxChar = null
                clientHandshakeChar = null
            }
            _connectedPeerCount.value = 0
            _connectedPeerIds.value = emptySet()
            pendingConnectDeferred?.completeExceptionally(
                IllegalStateException(error?.localizedDescription ?: "BLE peripheral disconnected"),
            )
        }
    }

    actual override suspend fun startAdvertising(
        serviceUuid: String,
        handshakePayload: ByteArray,
    ): Result<Unit> = startAdvertisingWithBeacon(
        serviceUuid = serviceUuid,
        handshakePayload = handshakePayload,
        beacon = null,
        roomPreviewJson = null,
    )

    actual override suspend fun startAdvertisingWithBeacon(
        serviceUuid: String,
        handshakePayload: ByteArray,
        beacon: BleProximityBeacon?,
        roomPreviewJson: ByteArray?,
    ): Result<Unit> = lifecycleMutex.withLock {
        val pm = ensurePeripheralManager()
        val state = awaitPeripheralManagerPoweredOn(pm)
        if (state != CBManagerStatePoweredOn) {
            return@withLock Result.failure(stateFailureException(state))
        }

        stopAdvertisingLocked()
        handshakeBytes = handshakePayload.copyOf()
        roomPreviewBytes = roomPreviewJson?.copyOf() ?: ByteArray(0)

        val txChar = CBMutableCharacteristic(
            type = CBUUID.UUIDWithString(SYNC_BLE_TX_CHAR_UUID),
            properties = CBCharacteristicPropertyNotify,
            value = null,
            permissions = CBAttributePermissionsReadable,
        )
        val rxChar = CBMutableCharacteristic(
            type = CBUUID.UUIDWithString(SYNC_BLE_RX_CHAR_UUID),
            properties = CBCharacteristicPropertyWrite or CBCharacteristicPropertyWriteWithoutResponse,
            value = null,
            permissions = CBAttributePermissionsWriteable,
        )
        val hsChar = CBMutableCharacteristic(
            type = CBUUID.UUIDWithString(SYNC_BLE_HANDSHAKE_CHAR_UUID),
            properties = CBCharacteristicPropertyRead,
            value = null,
            permissions = CBAttributePermissionsReadEncryptionRequired,
        )
        val roomInfoChar = CBMutableCharacteristic(
            type = CBUUID.UUIDWithString(SYNC_BLE_ROOM_INFO_CHAR_UUID),
            properties = CBCharacteristicPropertyRead,
            value = null,
            permissions = CBAttributePermissionsReadable,
        )
        val service = CBMutableService(type = CBUUID.UUIDWithString(serviceUuid), primary = true).apply {
            setCharacteristics(listOf(txChar, rxChar, hsChar, roomInfoChar))
        }
        serverTxChar = txChar

        val addDeferred = CompletableDeferred<Result<Unit>>()
        addServiceDeferred = addDeferred
        dispatch_async(bleQueue) {
            pm.removeAllServices()
            pm.addService(service)
        }
        val addResult = withTimeoutOrNull(BLE_OP_TIMEOUT_MS) { addDeferred.await() }
            ?: Result.failure(IllegalStateException("Timed out adding BLE GATT service"))
        addServiceDeferred = null
        if (addResult.isFailure) {
            return@withLock addResult
        }

        val advDeferred = CompletableDeferred<Result<Unit>>()
        startAdvertisingDeferred = advDeferred
        val advData = buildMap<Any?, Any?> {
            put(CBAdvertisementDataServiceUUIDsKey, listOf(CBUUID.UUIDWithString(serviceUuid)))
            if (beacon != null) {
                put(CBAdvertisementDataLocalNameKey, beacon.encodeCompactLocalName())
            }
        }
        dispatch_async(bleQueue) {
            pm.startAdvertising(advData)
        }
        val advResult = withTimeoutOrNull(BLE_OP_TIMEOUT_MS) { advDeferred.await() }
            ?: Result.failure(IllegalStateException("Timed out starting BLE advertising"))
        startAdvertisingDeferred = null
        if (advResult.isFailure) {
            stopAdvertisingLocked()
        }
        advResult
    }

    actual override fun updateRoomPreviewPayload(roomPreviewJson: ByteArray) {
        roomPreviewBytes = roomPreviewJson.copyOf()
    }

    actual override suspend fun readRoomPreviewInfo(peerId: String, serviceUuid: String): ByteArray? =
        previewReadMutex.withLock {
            val cm = ensureCentralManager()
            val state = awaitCentralManagerPoweredOn(cm)
            if (state != CBManagerStatePoweredOn) return@withLock null

            val peripheral = discoveredPeripherals[peerId] ?: runCatching {
                val uuid = NSUUID(uUIDString = peerId)
                cm.retrievePeripheralsWithIdentifiers(listOf(uuid)).firstOrNull() as? CBPeripheral
            }.getOrNull() ?: return@withLock null

            val deferred = CompletableDeferred<ByteArray?>()
            previewPeripheral = peripheral
            previewServiceUuid = serviceUuid
            previewReadDeferred = deferred

            return@withLock try {
                dispatch_async(bleQueue) {
                    cm.connectPeripheral(peripheral, options = null)
                }
                withTimeoutOrNull(BLE_PREVIEW_READ_TIMEOUT_MS) { deferred.await() }
            } finally {
                previewReadDeferred = null
                previewPeripheral = null
                dispatch_async(bleQueue) {
                    cm.cancelPeripheralConnection(peripheral)
                }
            }
        }

    actual override suspend fun stopAdvertising() {
        lifecycleMutex.withLock {
            stopAdvertisingLocked()
        }
    }

    actual override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = callbackFlow {
        if (CBManager.authorization != CBManagerAuthorizationAllowedAlways) {
            close()
            return@callbackFlow
        }
        val cm = ensureCentralManager()
        val state = awaitCentralManagerPoweredOn(cm)
        if (state != CBManagerStatePoweredOn) {
            close()
            return@callbackFlow
        }

        val listener: (BleDiscoveredPeer, CBPeripheral) -> Unit = { peer, _ ->
            trySend(peer)
        }
        proximityScanServiceUuid = serviceUuid
        proximityScanListener = listener
        dispatch_async(bleQueue) {
            cm.scanForPeripheralsWithServices(
                serviceUUIDs = listOf(CBUUID.UUIDWithString(serviceUuid)),
                options = mapOf<Any?, Any?>(CBCentralManagerScanOptionAllowDuplicatesKey to true),
            )
        }

        awaitClose {
            if (proximityScanListener === listener) {
                proximityScanListener = null
                proximityScanServiceUuid = null
                dispatch_async(bleQueue) {
                    if (connectScanListener == null) {
                        cm.stopScan()
                    }
                }
            }
        }
    }

    actual override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> = lifecycleMutex.withLock {
        val cm = ensureCentralManager()
        val state = awaitCentralManagerPoweredOn(cm)
        if (state != CBManagerStatePoweredOn) {
            return@withLock Result.failure(stateFailureException(state))
        }

        closeClientLocked()
        targetServiceUuid = serviceUuid

        val discoveredDeferred = CompletableDeferred<CBPeripheral>()
        connectScanListener = { _, peripheral ->
            if (!discoveredDeferred.isCompleted) {
                discoveredDeferred.complete(peripheral)
            }
        }
        val targetPeripheral = try {
            dispatch_async(bleQueue) {
                cm.scanForPeripheralsWithServices(
                    serviceUUIDs = listOf(CBUUID.UUIDWithString(serviceUuid)),
                    options = null,
                )
            }
            withTimeoutOrNull(BLE_CONNECT_TIMEOUT_MS) { discoveredDeferred.await() }
        } finally {
            connectScanListener = null
            dispatch_async(bleQueue) {
                val activeProximityUuid = proximityScanServiceUuid
                if (proximityScanListener == null || activeProximityUuid == null) {
                    cm.stopScan()
                } else {
                    cm.scanForPeripheralsWithServices(
                        serviceUUIDs = listOf(CBUUID.UUIDWithString(activeProximityUuid)),
                        options = mapOf<Any?, Any?>(CBCentralManagerScanOptionAllowDuplicatesKey to true),
                    )
                }
            }
        }
        if (targetPeripheral == null) {
            return@withLock Result.failure(
                IllegalStateException("Не удалось найти хост комнаты по Bluetooth LE. Убедитесь, что хост открыт рядом."),
            )
        }

        val connectDeferred = CompletableDeferred<HandshakeResult>()
        pendingConnectDeferred = connectDeferred
        connectedPeripheral = targetPeripheral

        dispatch_async(bleQueue) {
            cm.connectPeripheral(targetPeripheral, options = null)
        }

        val result = runCatching {
            val handshake = withTimeoutOrNull(BLE_CONNECT_TIMEOUT_MS) {
                connectDeferred.await()
            } ?: throw IllegalStateException("Timed out connecting to BLE peripheral")
            handshake.bytes
        }
        pendingConnectDeferred = null
        if (result.isFailure) {
            closeClientLocked()
        }
        result
    }

    actual override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {
        sendMutex.withLock {
            val frame = framer.encodeFrame(bytes)

            val pm = peripheralManager
            val txChar = serverTxChar
            if (pm != null && txChar != null) {
                val targets = withSubscribedCentralsLock {
                    if (targetPeerId != null) {
                        listOfNotNull(subscribedCentrals[targetPeerId])
                    } else {
                        subscribedCentrals.values.toList()
                    }
                }
                for (central in targets) {
                    val chunkSize = central.maximumUpdateValueLength.toInt()
                        .coerceIn(MIN_ATT_CHUNK_SIZE, BlePacketFramer.DEFAULT_MAX_CHUNK_SIZE)
                    val chunks = framer.chunk(frame, chunkSize)
                    for (chunk in chunks) {
                        sendNotifyChunkWithRetry(pm, txChar, central, chunk)
                    }
                }
                return@withLock
            }

            val peripheral = connectedPeripheral
            val rxChar = clientRxChar
            if (peripheral != null && rxChar != null) {
                val chunkSize = peripheral.maximumWriteValueLengthForType(CBCharacteristicWriteWithResponse).toInt()
                    .coerceIn(MIN_ATT_CHUNK_SIZE, BlePacketFramer.DEFAULT_MAX_CHUNK_SIZE)
                val chunks = framer.chunk(frame, chunkSize)
                for (chunk in chunks) {
                    val ack = CompletableDeferred<Boolean>()
                    pendingWriteDeferred = ack
                    val data = chunk.toNSData()
                    dispatch_async(bleQueue) {
                        peripheral.writeValue(data, forCharacteristic = rxChar, type = CBCharacteristicWriteWithResponse)
                    }
                    withTimeoutOrNull(BLE_WRITE_TIMEOUT_MS) { ack.await() }
                    pendingWriteDeferred = null
                }
            }
        }
    }

    actual override suspend fun close() {
        lifecycleMutex.withLock {
            stopAdvertisingLocked()
            closeClientLocked()
            framer.clear()
            _connectedPeerCount.value = 0
            _connectedPeerIds.value = emptySet()
        }
    }

    private suspend fun sendNotifyChunkWithRetry(
        pm: CBPeripheralManager,
        txChar: CBMutableCharacteristic,
        central: CBCentral,
        chunk: ByteArray,
    ) {
        val data = chunk.toNSData()
        repeat(MAX_NOTIFY_RETRIES) {
            val ready = CompletableDeferred<Unit>()
            readyToUpdateSubscribersDeferred = ready
            val sent = CompletableDeferred<Boolean>()
            dispatch_async(bleQueue) {
                val ok = pm.updateValue(data, forCharacteristic = txChar, onSubscribedCentrals = listOf(central))
                sent.complete(ok)
            }
            if (sent.await()) {
                readyToUpdateSubscribersDeferred = null
                return
            }
            withTimeoutOrNull(BLE_WRITE_TIMEOUT_MS) { ready.await() }
            readyToUpdateSubscribersDeferred = null
        }
    }

    private fun ensurePeripheralManager(): CBPeripheralManager {
        managerLock.lock()
        return try {
            peripheralManager ?: CBPeripheralManager(delegate = peripheralManagerDelegate, queue = bleQueue).also {
                peripheralManager = it
            }
        } finally {
            managerLock.unlock()
        }
    }

    private fun ensureCentralManager(): CBCentralManager {
        managerLock.lock()
        return try {
            centralManager ?: CBCentralManager(delegate = centralManagerDelegate, queue = bleQueue).also {
                centralManager = it
            }
        } finally {
            managerLock.unlock()
        }
    }

    private fun isTerminalManagerState(state: Long): Boolean =
        state == CBManagerStatePoweredOn ||
            state == CBManagerStateUnauthorized ||
            state == CBManagerStateUnsupported ||
            state == CBManagerStatePoweredOff

    private suspend fun awaitPeripheralManagerPoweredOn(pm: CBPeripheralManager): Long =
        awaitManagerTerminalState(
            waiters = peripheralStateWaiters,
            stateProvider = { pm.state },
        )

    private suspend fun awaitCentralManagerPoweredOn(cm: CBCentralManager): Long =
        awaitManagerTerminalState(
            waiters = centralStateWaiters,
            stateProvider = { cm.state },
        )

    private suspend fun awaitManagerTerminalState(
        waiters: MutableList<CompletableDeferred<Long>>,
        stateProvider: () -> Long,
    ): Long {
        val deferred = CompletableDeferred<Long>()
        val waitMs = if (CBManager.authorization == CBManagerAuthorizationNotDetermined) {
            BLE_AUTH_WAIT_TIMEOUT_MS
        } else {
            BLE_OP_TIMEOUT_MS
        }
        dispatch_async(bleQueue) {
            val current = stateProvider()
            if (isTerminalManagerState(current)) {
                deferred.complete(current)
            } else {
                waiters.add(deferred)
            }
        }
        return try {
            withTimeoutOrNull(waitMs) { deferred.await() } ?: run {
                val fallback = CompletableDeferred<Long>()
                dispatch_async(bleQueue) {
                    waiters.remove(deferred)
                    fallback.complete(stateProvider())
                }
                fallback.await()
            }
        } finally {
            dispatch_async(bleQueue) {
                waiters.remove(deferred)
            }
        }
    }

    private fun stopAdvertisingLocked() {
        val pm = peripheralManager
        serverTxChar = null
        if (pm != null) {
            dispatch_async(bleQueue) {
                if (pm.isAdvertising) {
                    pm.stopAdvertising()
                }
                pm.removeAllServices()
            }
        }
        withSubscribedCentralsLock {
            subscribedCentrals.clear()
            _connectedPeerCount.value = if (connectedPeripheral != null) 1 else 0
            _connectedPeerIds.value = if (connectedPeripheral != null) setOf(HOST_PEER_ID) else emptySet()
        }
    }

    private fun closeClientLocked() {
        connectScanListener = null
        pendingConnectDeferred?.cancel()
        pendingConnectDeferred = null
        pendingWriteDeferred?.cancel()
        pendingWriteDeferred = null
        val cm = centralManager
        val peripheral = connectedPeripheral
        connectedPeripheral = null
        clientRxChar = null
        clientHandshakeChar = null
        if (cm != null) {
            dispatch_async(bleQueue) {
                if (proximityScanListener == null) {
                    cm.stopScan()
                }
                if (peripheral != null) {
                    cm.cancelPeripheralConnection(peripheral)
                }
            }
        }
        framer.clearPeer(HOST_PEER_ID)
    }

    private fun stateFailureException(state: Long): Throwable {
        val message = describeManagerState(state)
        return if (state == CBManagerStateUnauthorized) {
            SyncPermissionRequiredException(message, requiresSettings = true)
        } else {
            IllegalStateException(message)
        }
    }

    private fun describeManagerState(state: Long): String = when (state) {
        CBManagerStateUnauthorized ->
            "Доступ к Bluetooth запрещён. Разрешите доступ в настройках приложения."
        CBManagerStateUnsupported ->
            "Устройство не поддерживает Bluetooth LE."
        CBManagerStatePoweredOff ->
            "Bluetooth выключен. Включите Bluetooth и повторите попытку."
        else ->
            "Bluetooth не готов к работе (состояние $state)."
    }

    private fun ByteArray.toNSData(): NSData {
        if (isEmpty()) return NSData()
        return usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
    }

    private fun NSData.toByteArray(): ByteArray {
        val len = length.toInt()
        if (len <= 0) return ByteArray(0)
        val out = ByteArray(len)
        val src = bytes ?: return ByteArray(0)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, length)
        }
        return out
    }

    companion object {
        private const val HOST_PEER_ID = "host"
        private const val MIN_ATT_CHUNK_SIZE = 20
        private const val BLE_OP_TIMEOUT_MS = 10_000L
        private const val BLE_AUTH_WAIT_TIMEOUT_MS = 60_000L
        private const val BLE_CONNECT_TIMEOUT_MS = 15_000L
        private const val BLE_WRITE_TIMEOUT_MS = 2_000L
        private const val BLE_PREVIEW_READ_TIMEOUT_MS = 4_000L
        private const val MAX_NOTIFY_RETRIES = 4
    }
}
