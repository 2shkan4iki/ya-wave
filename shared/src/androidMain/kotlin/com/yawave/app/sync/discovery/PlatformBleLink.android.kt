package com.yawave.app.sync.discovery

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import com.yawave.app.sync.transport.BlePacketFramer
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

actual class PlatformBleLink actual constructor() : BleLinkAdapter {

    private val framer = BlePacketFramer()
    private val lifecycleMutex = Mutex()
    private val sendMutex = Mutex()

    private val _incomingGattPackets = MutableSharedFlow<BlePacket>(extraBufferCapacity = 256)
    actual override val incomingGattPackets: Flow<BlePacket> = _incomingGattPackets.asSharedFlow()

    private val _connectedPeerCount = MutableStateFlow(0)
    actual override val connectedPeerCount: StateFlow<Int> = _connectedPeerCount.asStateFlow()

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    actual override val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    // Host GATT server state
    private val connectedServerDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val deviceMaxChunkSizes = ConcurrentHashMap<String, Int>()
    @Volatile
    private var gattServer: BluetoothGattServer? = null
    @Volatile
    private var serverTxCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile
    private var serverRxUuid: UUID = UUID.fromString(SYNC_BLE_RX_CHAR_UUID)
    @Volatile
    private var serverHandshakeUuid: UUID = UUID.fromString(SYNC_BLE_HANDSHAKE_CHAR_UUID)
    @Volatile
    private var serverRoomInfoUuid: UUID = UUID.fromString(SYNC_BLE_ROOM_INFO_CHAR_UUID)
    @Volatile
    private var handshakeBytes: ByteArray = ByteArray(0)
    @Volatile
    private var roomPreviewBytes: ByteArray = ByteArray(0)
    @Volatile
    private var advertiser: BluetoothLeAdvertiser? = null
    @Volatile
    private var activeAdvertiseCallback: AdvertiseCallback? = null
    @Volatile
    private var notificationAck: CompletableDeferred<Unit>? = null

    private class HandshakeResult(val bytes: ByteArray?)

    // Guest GATT client state
    @Volatile
    private var clientGatt: BluetoothGatt? = null
    @Volatile
    private var clientRxCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile
    private var clientMaxChunkSize: Int = DEFAULT_ATT_CHUNK_SIZE
    @Volatile
    private var pendingConnectDeferred: CompletableDeferred<HandshakeResult>? = null
    @Volatile
    private var pendingWriteDeferred: CompletableDeferred<Boolean>? = null

    actual override val isSupported: Boolean
        get() {
            val ctx = PlatformAssetStorage.contextOrNull() ?: return false
            if (!ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
                return false
            }
            val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return false
            return manager.adapter != null
        }

    @SuppressLint("MissingPermission")
    actual override suspend fun startAdvertising(
        serviceUuid: String,
        handshakePayload: ByteArray,
    ): Result<Unit> = startAdvertisingWithBeacon(
        serviceUuid = serviceUuid,
        handshakePayload = handshakePayload,
        beacon = null,
        roomPreviewJson = null,
    )

    @SuppressLint("MissingPermission")
    actual override suspend fun startAdvertisingWithBeacon(
        serviceUuid: String,
        handshakePayload: ByteArray,
        beacon: BleProximityBeacon?,
        roomPreviewJson: ByteArray?,
    ): Result<Unit> = lifecycleMutex.withLock {
        val ctx = PlatformAssetStorage.contextOrNull()
            ?: return@withLock Result.failure(IllegalStateException("Android Context is not initialized"))
        if (!hasAdvertisePermission(ctx)) {
            return@withLock Result.failure(
                SyncPermissionRequiredException(
                    "Нужен доступ к Bluetooth («Устройства поблизости») для работы офлайн-комнаты по BLE.",
                    requiresSettings = true,
                ),
            )
        }
        if (!hasConnectPermission(ctx)) {
            return@withLock Result.failure(
                SyncPermissionRequiredException(
                    "Нужен доступ к Bluetooth («Устройства поблизости») для работы офлайн-комнаты по BLE.",
                    requiresSettings = true,
                ),
            )
        }

        val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return@withLock Result.failure(IllegalStateException("BluetoothManager unavailable"))
        val adapter = manager.adapter
            ?: return@withLock Result.failure(IllegalStateException("BluetoothAdapter unavailable"))
        if (!adapter.isEnabled) {
            return@withLock Result.failure(IllegalStateException("Bluetooth выключен. Включите Bluetooth и повторите попытку."))
        }
        val leAdvertiser = adapter.bluetoothLeAdvertiser
            ?: return@withLock Result.failure(UnsupportedOperationException("Устройство не поддерживает раздачу Bluetooth LE (BLE Advertising)."))

        stopAdvertisingLocked()
        handshakeBytes = handshakePayload.copyOf()
        roomPreviewBytes = roomPreviewJson?.copyOf() ?: ByteArray(0)

        val parsedServiceUuid = runCatching { UUID.fromString(serviceUuid) }.getOrElse {
            return@withLock Result.failure(it)
        }
        val txUuid = UUID.fromString(SYNC_BLE_TX_CHAR_UUID)
        val rxUuid = UUID.fromString(SYNC_BLE_RX_CHAR_UUID)
        val hsUuid = UUID.fromString(SYNC_BLE_HANDSHAKE_CHAR_UUID)
        val roomInfoUuid = UUID.fromString(SYNC_BLE_ROOM_INFO_CHAR_UUID)
        serverRxUuid = rxUuid
        serverHandshakeUuid = hsUuid
        serverRoomInfoUuid = roomInfoUuid

        val serviceAddedDeferred = CompletableDeferred<Boolean>()
        val serverCallback = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
                if (!serviceAddedDeferred.isCompleted) {
                    serviceAddedDeferred.complete(status == BluetoothGatt.GATT_SUCCESS)
                }
            }

            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                val peerId = device.address ?: return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connectedServerDevices[peerId] = device
                    deviceMaxChunkSizes.putIfAbsent(peerId, DEFAULT_ATT_CHUNK_SIZE)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectedServerDevices.remove(peerId)
                    deviceMaxChunkSizes.remove(peerId)
                    framer.clearPeer(peerId)
                }
                _connectedPeerCount.value = connectedServerDevices.size
                _connectedPeerIds.value = connectedServerDevices.keys.toSet()
            }

            override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
                val peerId = device.address ?: return
                deviceMaxChunkSizes[peerId] = (mtu - ATT_HEADER_BYTES).coerceIn(MIN_ATT_CHUNK_SIZE, MAX_ATT_CHUNK_SIZE)
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic,
            ) {
                val server = gattServer ?: return
                val payload = when (characteristic.uuid) {
                    serverHandshakeUuid -> handshakeBytes
                    serverRoomInfoUuid -> roomPreviewBytes
                    else -> null
                }
                if (payload != null) {
                    if (offset < 0 || offset > payload.size) {
                        runCatching { server.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null) }
                    } else {
                        val slice = payload.copyOfRange(offset, payload.size)
                        runCatching { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice) }
                    }
                } else {
                    runCatching { server.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null) }
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                val server = gattServer
                if (characteristic.uuid == serverRxUuid) {
                    val peerId = device.address ?: "ble-peer"
                    val bytes = value ?: ByteArray(0)
                    framer.feed(peerId, bytes).forEach { frame ->
                        _incomingGattPackets.tryEmit(BlePacket(senderPeerId = peerId, bytes = frame))
                    }
                    if (responseNeeded && server != null) {
                        runCatching { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
                    }
                } else if (responseNeeded && server != null) {
                    runCatching { server.sendResponse(device, requestId, BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, null) }
                }
            }

            override fun onDescriptorWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                descriptor: BluetoothGattDescriptor,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                if (responseNeeded) {
                    runCatching { gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
                }
            }

            override fun onNotificationSent(device: BluetoothDevice, status: Int) {
                notificationAck?.complete(Unit)
            }
        }

        val server = runCatching { manager.openGattServer(ctx, serverCallback) }.getOrElse { err ->
            return@withLock Result.failure(err)
        } ?: return@withLock Result.failure(IllegalStateException("Unable to open BluetoothGattServer"))

        val txChar = BluetoothGattCharacteristic(
            txUuid,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
                ),
            )
        }
        val rxChar = BluetoothGattCharacteristic(
            rxUuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        val hsChar = BluetoothGattCharacteristic(
            hsUuid,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM,
        )
        val roomInfoChar = BluetoothGattCharacteristic(
            roomInfoUuid,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        val service = BluetoothGattService(parsedServiceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(txChar)
            addCharacteristic(rxChar)
            addCharacteristic(hsChar)
            addCharacteristic(roomInfoChar)
        }

        gattServer = server
        serverTxCharacteristic = txChar

        val addStarted = runCatching { server.addService(service) }.getOrElse { err ->
            stopAdvertisingLocked()
            return@withLock Result.failure(err)
        }
        if (!addStarted) {
            stopAdvertisingLocked()
            return@withLock Result.failure(IllegalStateException("BluetoothGattServer.addService returned false"))
        }
        val added = withTimeoutOrNull(GATT_OP_TIMEOUT_MS) { serviceAddedDeferred.await() } ?: false
        if (!added) {
            stopAdvertisingLocked()
            return@withLock Result.failure(IllegalStateException("Timed out adding BLE GATT service"))
        }

        val advDeferred = CompletableDeferred<Result<Unit>>()
        val advCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                if (!advDeferred.isCompleted) {
                    advDeferred.complete(Result.success(Unit))
                }
            }

            override fun onStartFailure(errorCode: Int) {
                if (!advDeferred.isCompleted) {
                    advDeferred.complete(Result.failure(IllegalStateException("BLE advertising failed with code $errorCode")))
                }
            }
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(parsedServiceUuid))
            .build()
        val scanResponse = beacon?.let {
            AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addManufacturerData(SYNC_BLE_MANUFACTURER_ID, it.encodeToBytes())
                .build()
        }

        advertiser = leAdvertiser
        activeAdvertiseCallback = advCallback

        runCatching {
            if (scanResponse != null) {
                leAdvertiser.startAdvertising(settings, data, scanResponse, advCallback)
            } else {
                leAdvertiser.startAdvertising(settings, data, advCallback)
            }
        }.onFailure { err ->
            stopAdvertisingLocked()
            return@withLock Result.failure(err)
        }

        val result = withTimeoutOrNull(GATT_OP_TIMEOUT_MS) { advDeferred.await() }
            ?: Result.failure(IllegalStateException("Timed out starting BLE advertising"))
        if (result.isFailure) {
            stopAdvertisingLocked()
        }
        result
    }

    actual override fun updateRoomPreviewPayload(roomPreviewJson: ByteArray) {
        roomPreviewBytes = roomPreviewJson.copyOf()
    }

    @SuppressLint("MissingPermission")
    actual override suspend fun readRoomPreviewInfo(peerId: String, serviceUuid: String): ByteArray? {
        val ctx = PlatformAssetStorage.contextOrNull() ?: return null
        if (!hasConnectPermission(ctx)) return null
        val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return null
        val adapter = manager.adapter?.takeIf { it.isEnabled } ?: return null
        val parsedServiceUuid = runCatching { UUID.fromString(serviceUuid) }.getOrNull() ?: return null
        val roomInfoUuid = UUID.fromString(SYNC_BLE_ROOM_INFO_CHAR_UUID)
        val device = runCatching { adapter.getRemoteDevice(peerId) }.getOrNull() ?: return null

        val readDeferred = CompletableDeferred<ByteArray?>()
        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!readDeferred.isCompleted) readDeferred.complete(null)
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    val mtuOk = runCatching { gatt.requestMtu(REQUESTED_MTU) }.getOrDefault(false)
                    if (!mtuOk) {
                        val discOk = runCatching { gatt.discoverServices() }.getOrDefault(false)
                        if (!discOk && !readDeferred.isCompleted) readDeferred.complete(null)
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                val discOk = runCatching { gatt.discoverServices() }.getOrDefault(false)
                if (!discOk && !readDeferred.isCompleted) readDeferred.complete(null)
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    if (!readDeferred.isCompleted) readDeferred.complete(null)
                    return
                }
                val char = gatt.getService(parsedServiceUuid)?.getCharacteristic(roomInfoUuid)
                if (char == null) {
                    if (!readDeferred.isCompleted) readDeferred.complete(null)
                    return
                }
                val started = runCatching { gatt.readCharacteristic(char) }.getOrDefault(false)
                if (!started && !readDeferred.isCompleted) readDeferred.complete(null)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value
                if (!readDeferred.isCompleted) {
                    readDeferred.complete(if (status == BluetoothGatt.GATT_SUCCESS) bytes else null)
                }
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                if (!readDeferred.isCompleted) {
                    readDeferred.complete(if (status == BluetoothGatt.GATT_SUCCESS) value else null)
                }
            }
        }

        var gatt: BluetoothGatt? = null
        return try {
            gatt = try {
                @Suppress("DEPRECATION")
                device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } catch (_: SecurityException) {
                return null
            } catch (_: Throwable) {
                return null
            }
            if (gatt == null) return null
            withTimeoutOrNull(PREVIEW_READ_TIMEOUT_MS) { readDeferred.await() }
        } finally {
            if (gatt != null) {
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
            }
        }
    }

    actual override suspend fun stopAdvertising() {
        withContext(Dispatchers.IO) {
            lifecycleMutex.withLock {
                stopAdvertisingLocked()
            }
        }
    }

    @SuppressLint("MissingPermission")
    actual override fun scanPeers(serviceUuid: String): Flow<BleDiscoveredPeer> = callbackFlow {
        val ctx = PlatformAssetStorage.contextOrNull()
        if (ctx == null || !hasScanPermission(ctx)) {
            close()
            return@callbackFlow
        }
        val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        val scanner: BluetoothLeScanner? = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        val parsedUuid = runCatching { UUID.fromString(serviceUuid) }.getOrNull()
        if (scanner == null || parsedUuid == null) {
            close()
            return@callbackFlow
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val address = device.address ?: return
                val name = runCatching { result.scanRecord?.deviceName ?: device.name }.getOrNull()
                val beaconData = runCatching {
                    result.scanRecord?.getManufacturerSpecificData(SYNC_BLE_MANUFACTURER_ID)
                        ?: result.scanRecord?.getServiceData(ParcelUuid(parsedUuid))
                }.getOrNull()
                trySend(
                    BleDiscoveredPeer(
                        peerId = address,
                        name = name,
                        handshakePayload = null,
                        rssiDbm = result.rssi,
                        serviceData = beaconData,
                    ),
                )
            }

            override fun onScanFailed(errorCode: Int) {
                close()
            }
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(parsedUuid))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val started = runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            true
        }.getOrDefault(false)

        if (!started) {
            close()
            return@callbackFlow
        }

        awaitClose {
            runCatching { scanner.stopScan(callback) }
        }
    }

    @SuppressLint("MissingPermission")
    actual override suspend fun connectAsCentral(serviceUuid: String): Result<ByteArray?> = lifecycleMutex.withLock {
        val ctx = PlatformAssetStorage.contextOrNull()
            ?: return@withLock Result.failure(IllegalStateException("Android Context is not initialized"))
        if (!hasScanPermission(ctx)) {
            val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "Нужен доступ к Bluetooth («Устройства поблизости») для поиска и подключения по BLE."
            } else {
                "Нужен доступ к геолокации для поиска устройств Bluetooth LE на Android 8–11."
            }
            return@withLock Result.failure(SyncPermissionRequiredException(message, requiresSettings = true))
        }
        if (!hasConnectPermission(ctx)) {
            return@withLock Result.failure(
                SyncPermissionRequiredException(
                    "Нужен доступ к Bluetooth («Устройства поблизости») для поиска и подключения по BLE.",
                    requiresSettings = true,
                ),
            )
        }

        val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return@withLock Result.failure(IllegalStateException("BluetoothManager unavailable"))
        val adapter = manager.adapter
            ?: return@withLock Result.failure(IllegalStateException("BluetoothAdapter unavailable"))
        if (!adapter.isEnabled) {
            return@withLock Result.failure(IllegalStateException("Bluetooth выключен. Включите Bluetooth и повторите попытку."))
        }
        val scanner = adapter.bluetoothLeScanner
            ?: return@withLock Result.failure(IllegalStateException("BluetoothLeScanner unavailable"))
        val parsedServiceUuid = runCatching { UUID.fromString(serviceUuid) }.getOrElse {
            return@withLock Result.failure(it)
        }

        closeClientLocked()

        val foundDevice = withTimeoutOrNull(SCAN_CONNECT_TIMEOUT_MS) {
            scanFirstDevice(scanner, parsedServiceUuid).firstOrNull()
        } ?: return@withLock Result.failure(
            IllegalStateException("Не удалось найти хост комнаты по Bluetooth LE. Убедитесь, что хост открыт рядом."),
        )

        val connectDeferred = CompletableDeferred<HandshakeResult>()
        pendingConnectDeferred = connectDeferred

        val txUuid = UUID.fromString(SYNC_BLE_TX_CHAR_UUID)
        val rxUuid = UUID.fromString(SYNC_BLE_RX_CHAR_UUID)
        val hsUuid = UUID.fromString(SYNC_BLE_HANDSHAKE_CHAR_UUID)

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    framer.clearPeer(HOST_PEER_ID)
                    _connectedPeerCount.value = 0
                    _connectedPeerIds.value = emptySet()
                    if (!connectDeferred.isCompleted) {
                        connectDeferred.completeExceptionally(
                            IllegalStateException("BLE GATT disconnected (status=$status)"),
                        )
                    }
                    runCatching { gatt.close() }
                    if (clientGatt === gatt) {
                        clientGatt = null
                        clientRxCharacteristic = null
                    }
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    val mtuRequested = runCatching { gatt.requestMtu(REQUESTED_MTU) }.getOrDefault(false)
                    if (!mtuRequested) {
                        runCatching { gatt.discoverServices() }
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    clientMaxChunkSize = (mtu - ATT_HEADER_BYTES).coerceIn(MIN_ATT_CHUNK_SIZE, MAX_ATT_CHUNK_SIZE)
                }
                runCatching { gatt.discoverServices() }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    if (!connectDeferred.isCompleted) {
                        connectDeferred.completeExceptionally(IllegalStateException("Service discovery failed ($status)"))
                    }
                    return
                }
                val service = gatt.getService(parsedServiceUuid)
                val txChar = service?.getCharacteristic(txUuid)
                val rxChar = service?.getCharacteristic(rxUuid)
                if (service == null || txChar == null || rxChar == null) {
                    if (!connectDeferred.isCompleted) {
                        connectDeferred.completeExceptionally(IllegalStateException("Sync BLE GATT characteristics missing"))
                    }
                    return
                }
                clientRxCharacteristic = rxChar
                runCatching { gatt.setCharacteristicNotification(txChar, true) }
                val cccd = txChar.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    val writeOk = writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    if (!writeOk) {
                        proceedAfterSubscribe(gatt, service.getCharacteristic(hsUuid), connectDeferred)
                    }
                } else {
                    proceedAfterSubscribe(gatt, service.getCharacteristic(hsUuid), connectDeferred)
                }
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                val hsChar = gatt.getService(parsedServiceUuid)?.getCharacteristic(hsUuid)
                proceedAfterSubscribe(gatt, hsChar, connectDeferred)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value
                handleHandshakeRead(characteristic, bytes, status, connectDeferred)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                handleHandshakeRead(characteristic, value, status, connectDeferred)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                handleClientNotification(characteristic, bytes)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                handleClientNotification(characteristic, value)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                pendingWriteDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            private fun handleClientNotification(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                if (characteristic.uuid != txUuid) return
                framer.feed(HOST_PEER_ID, value).forEach { frame ->
                    _incomingGattPackets.tryEmit(BlePacket(senderPeerId = HOST_PEER_ID, bytes = frame))
                }
            }
        }

        val gatt = runCatching {
            @Suppress("DEPRECATION")
            foundDevice.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }.getOrElse { err ->
            pendingConnectDeferred = null
            return@withLock Result.failure(err)
        }
        if (gatt == null) {
            pendingConnectDeferred = null
            return@withLock Result.failure(IllegalStateException("connectGatt returned null"))
        }
        clientGatt = gatt

        val result = runCatching {
            val handshake = withTimeoutOrNull(SCAN_CONNECT_TIMEOUT_MS) {
                connectDeferred.await()
            } ?: throw IllegalStateException("Timed out connecting to BLE GATT service")
            handshake.bytes
        }
        pendingConnectDeferred = null
        if (result.isFailure) {
            closeClientLocked()
        }
        result
    }

    @SuppressLint("MissingPermission")
    actual override suspend fun sendGattPacket(bytes: ByteArray, targetPeerId: String?) {
        sendMutex.withLock {
            val frame = framer.encodeFrame(bytes)

            val server = gattServer
            val serverTx = serverTxCharacteristic
            if (server != null && serverTx != null) {
                val targets = if (targetPeerId != null) {
                    listOfNotNull(connectedServerDevices[targetPeerId])
                } else {
                    connectedServerDevices.values.toList()
                }
                for (device in targets) {
                    val peerId = device.address ?: continue
                    val chunkSize = deviceMaxChunkSizes[peerId] ?: DEFAULT_ATT_CHUNK_SIZE
                    val chunks = framer.chunk(frame, chunkSize)
                    for (chunk in chunks) {
                        val ack = CompletableDeferred<Unit>()
                        notificationAck = ack
                        val sent = notifyCharacteristicCompat(server, device, serverTx, chunk)
                        if (sent) {
                            withTimeoutOrNull(GATT_WRITE_ACK_TIMEOUT_MS) { ack.await() }
                        }
                        notificationAck = null
                    }
                }
                return@withLock
            }

            val gatt = clientGatt
            val rxChar = clientRxCharacteristic
            if (gatt != null && rxChar != null) {
                val chunks = framer.chunk(frame, clientMaxChunkSize)
                for (chunk in chunks) {
                    val ack = CompletableDeferred<Boolean>()
                    pendingWriteDeferred = ack
                    val ok = writeCharacteristicCompat(gatt, rxChar, chunk)
                    if (ok) {
                        withTimeoutOrNull(GATT_WRITE_ACK_TIMEOUT_MS) { ack.await() }
                    }
                    pendingWriteDeferred = null
                }
            }
        }
    }

    actual override suspend fun close() {
        withContext(Dispatchers.IO) {
            lifecycleMutex.withLock {
                stopAdvertisingLocked()
                closeClientLocked()
                framer.clear()
                _connectedPeerCount.value = 0
                _connectedPeerIds.value = emptySet()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun proceedAfterSubscribe(
        gatt: BluetoothGatt,
        handshakeChar: BluetoothGattCharacteristic?,
        connectDeferred: CompletableDeferred<HandshakeResult>,
    ) {
        if (handshakeChar != null) {
            val readStarted = runCatching { gatt.readCharacteristic(handshakeChar) }.getOrDefault(false)
            if (!readStarted && !connectDeferred.isCompleted) {
                _connectedPeerCount.value = 1
                _connectedPeerIds.value = setOf(HOST_PEER_ID)
                connectDeferred.complete(HandshakeResult(null))
            }
        } else if (!connectDeferred.isCompleted) {
            _connectedPeerCount.value = 1
            _connectedPeerIds.value = setOf(HOST_PEER_ID)
            connectDeferred.complete(HandshakeResult(null))
        }
    }

    private fun handleHandshakeRead(
        characteristic: BluetoothGattCharacteristic,
        bytes: ByteArray?,
        status: Int,
        connectDeferred: CompletableDeferred<HandshakeResult>,
    ) {
        if (characteristic.uuid != UUID.fromString(SYNC_BLE_HANDSHAKE_CHAR_UUID)) return
        _connectedPeerCount.value = 1
        _connectedPeerIds.value = setOf(HOST_PEER_ID)
        if (!connectDeferred.isCompleted) {
            val payload = if (status == BluetoothGatt.GATT_SUCCESS) bytes else null
            connectDeferred.complete(HandshakeResult(payload))
        }
    }

    @SuppressLint("MissingPermission")
    private fun scanFirstDevice(
        scanner: BluetoothLeScanner,
        serviceUuid: UUID,
    ): Flow<BluetoothDevice> = callbackFlow {
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                trySend(device)
                close()
            }

            override fun onScanFailed(errorCode: Int) {
                close()
            }
        }
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(serviceUuid))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val started = runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            true
        }.getOrDefault(false)
        if (!started) {
            close()
            return@callbackFlow
        }
        awaitClose {
            runCatching { scanner.stopScan(callback) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertisingLocked() {
        val cb = activeAdvertiseCallback
        val adv = advertiser
        activeAdvertiseCallback = null
        advertiser = null
        if (cb != null && adv != null) {
            runCatching { adv.stopAdvertising(cb) }
        }
        connectedServerDevices.clear()
        deviceMaxChunkSizes.clear()
        serverTxCharacteristic = null
        gattServer?.let { server ->
            runCatching { server.close() }
        }
        gattServer = null
        _connectedPeerCount.value = if (clientGatt != null) 1 else 0
        _connectedPeerIds.value = if (clientGatt != null) setOf(HOST_PEER_ID) else emptySet()
    }

    @SuppressLint("MissingPermission")
    private fun closeClientLocked() {
        pendingConnectDeferred?.cancel()
        pendingConnectDeferred = null
        pendingWriteDeferred?.cancel()
        pendingWriteDeferred = null
        clientRxCharacteristic = null
        clientMaxChunkSize = DEFAULT_ATT_CHUNK_SIZE
        clientGatt?.let { gatt ->
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
        clientGatt = null
        framer.clearPeer(HOST_PEER_ID)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun notifyCharacteristicCompat(
        server: BluetoothGattServer,
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(device, characteristic, false, value) == BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.value = value
            server.notifyCharacteristicChanged(device, characteristic, false)
        }
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            characteristic.value = value
            gatt.writeCharacteristic(characteristic)
        }
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            gatt.writeDescriptor(descriptor)
        }
    }.getOrDefault(false)

    private fun hasAdvertisePermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasConnectPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasScanPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }

    companion object {
        private const val HOST_PEER_ID = "host"
        private const val REQUESTED_MTU = 247
        private const val ATT_HEADER_BYTES = 3
        private const val MIN_ATT_CHUNK_SIZE = 20
        private const val DEFAULT_ATT_CHUNK_SIZE = 20
        private const val MAX_ATT_CHUNK_SIZE = BlePacketFramer.DEFAULT_MAX_CHUNK_SIZE
        private const val GATT_OP_TIMEOUT_MS = 10_000L
        private const val SCAN_CONNECT_TIMEOUT_MS = 15_000L
        private const val GATT_WRITE_ACK_TIMEOUT_MS = 2_000L
        private const val PREVIEW_READ_TIMEOUT_MS = 4_000L
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
