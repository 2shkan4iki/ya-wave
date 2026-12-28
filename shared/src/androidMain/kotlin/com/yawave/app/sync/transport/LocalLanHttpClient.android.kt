package com.yawave.app.sync.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.yawave.app.network.sharedBaseOkHttpClient
import com.yawave.app.ui.assets.PlatformAssetStorage
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

internal actual fun createLocalLanHttpClient(
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient = HttpClient(OkHttp) {
    engine {
        preconfigured = sharedBaseOkHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(LocalLanSocketFactory())
            .build()
    }
    configure()
}

private class LocalLanSocketFactory : SocketFactory() {

    override fun createSocket(): Socket = LocalLanSocket()

    override fun createSocket(host: String, port: Int): Socket {
        val remote = InetSocketAddress(host, port)
        return createConnectedSocket(
            targetHostIp = remote.address?.hostAddress,
            remoteAddress = remote,
            localAddress = null,
        )
    }

    override fun createSocket(
        host: String,
        port: Int,
        localHost: InetAddress,
        localPort: Int,
    ): Socket {
        val remote = InetSocketAddress(host, port)
        return createConnectedSocket(
            targetHostIp = remote.address?.hostAddress,
            remoteAddress = remote,
            localAddress = InetSocketAddress(localHost, localPort),
        )
    }

    override fun createSocket(host: InetAddress, port: Int): Socket =
        createConnectedSocket(
            targetHostIp = host.hostAddress,
            remoteAddress = InetSocketAddress(host, port),
            localAddress = null,
        )

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = createConnectedSocket(
        targetHostIp = address.hostAddress,
        remoteAddress = InetSocketAddress(address, port),
        localAddress = InetSocketAddress(localAddress, localPort),
    )

    private fun createConnectedSocket(
        targetHostIp: String?,
        remoteAddress: InetSocketAddress,
        localAddress: InetSocketAddress?,
    ): Socket {
        val socket = Socket()
        try {
            bindSocketToLanNetwork(socket, targetHostIp)
            if (localAddress != null) {
                socket.bind(localAddress)
            }
            socket.connect(remoteAddress)
            return socket
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
    }
}

private class LocalLanSocket : Socket() {
    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        val resolvedIp = (endpoint as? InetSocketAddress)?.address?.hostAddress
        bindSocketToLanNetwork(this, resolvedIp)
        super.connect(endpoint, timeout)
    }
}

private fun bindSocketToLanNetwork(socket: Socket, targetHostIp: String?) {
    runCatching {
        val normalizedIp = targetHostIp?.trim()?.takeIf { it.isNotEmpty() } ?: return@runCatching
        if (!isPrivateOrLinkLocalIpv4(normalizedIp)) return@runCatching
        val appContext = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return@runCatching
        val connectivityManager =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching
        val network = selectLanNetwork(connectivityManager, normalizedIp) ?: return@runCatching
        network.bindSocket(socket)
    }
}

private fun selectLanNetwork(
    connectivityManager: ConnectivityManager,
    targetHostIp: String?,
): Network? {
    @Suppress("DEPRECATION")
    val allNetworks = connectivityManager.allNetworks
    if (allNetworks.isEmpty()) return null

    val lanNetworks = allNetworks.mapNotNull { network ->
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return@mapNotNull null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!isWifi && !isEthernet) return@mapNotNull null
        network to isWifi
    }
    if (lanNetworks.isEmpty()) return null

    val targetIpv4 = targetHostIp?.let(::parseIpv4IntOrNull)
    if (targetIpv4 != null) {
        val subnetMatch = lanNetworks
            .sortedByDescending { (_, isWifi) -> isWifi }
            .firstOrNull { (network, _) ->
                val linkProps = connectivityManager.getLinkProperties(network) ?: return@firstOrNull false
                linkProps.linkAddresses.any { linkAddress ->
                    val ipv4 = linkAddress.address as? Inet4Address ?: return@any false
                    isSameIpv4Subnet(ipv4, linkAddress.prefixLength, targetIpv4)
                }
            }
        if (subnetMatch != null) {
            return subnetMatch.first
        }
    }

    val activeNetwork = connectivityManager.activeNetwork
    val activeCaps = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
    val activeIsDirectLan = activeCaps != null &&
        !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
        (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    if (activeIsDirectLan) {
        return null
    }

    return lanNetworks.firstOrNull { (_, isWifi) -> isWifi }?.first
        ?: lanNetworks.firstOrNull()?.first
}

private fun parseIpv4IntOrNull(host: String): Int? {
    val octets = parseIpv4Octets(host) ?: return null
    return (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8) or octets[3]
}

private fun isSameIpv4Subnet(
    localAddress: Inet4Address,
    prefixLength: Int,
    targetIpv4: Int,
): Boolean {
    if (prefixLength !in 1..32) return false
    val bytes = localAddress.address
    if (bytes.size != 4) return false
    val localIpv4 = ((bytes[0].toInt() and 0xFF) shl 24) or
        ((bytes[1].toInt() and 0xFF) shl 16) or
        ((bytes[2].toInt() and 0xFF) shl 8) or
        (bytes[3].toInt() and 0xFF)
    val mask = if (prefixLength == 32) -1 else (-1 shl (32 - prefixLength))
    return (localIpv4 and mask) == (targetIpv4 and mask)
}
