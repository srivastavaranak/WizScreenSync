package com.wizscreensync.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/** All UDP communication with Philips WiZ bulbs on port 38899. */
object WizUdpClient {

    private const val TAG = "WizUdpClient"
    private const val WIZ_PORT = 38899
    private const val BROADCAST_ADDRESS = "255.255.255.255"
    private const val BROADCAST_PHASE_MS = 1600L
    private const val SWEEP_PHASE_MS = 1500L
    private const val RECEIVE_BUFFER_SIZE = 2048

    data class WifiNetworkInfo(
        val network: Network?,
        val localIp: String?,
        val broadcastIp: String?
    )

    sealed class TestBulbResult {
        data class Success(val ip: String, val mac: String, val name: String) : TestBulbResult()
        data class Unreachable(val message: String) : TestBulbResult()
    }

    // Reusable socket & address cache for zero-IPC high-frequency sendColor calls
    private val sendLock = Any()
    private var persistentSocket: DatagramSocket? = null
    private var persistentSocketNetwork: Network? = null
    private var lastNetworkRefreshMs: Long = 0L
    @Volatile private var cachedIpString: String = ""
    @Volatile private var cachedAddress: InetAddress? = null

    // -------------------------------------------------------------------------
    // Wi-Fi network & subnet discovery
    // -------------------------------------------------------------------------
    fun getWifiNetworkInfo(context: Context): WifiNetworkInfo {
        return try {
            val cm = context.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

            @Suppress("DEPRECATION")
            val wifiNetwork = cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }

            if (wifiNetwork != null) {
                val linkProps = cm.getLinkProperties(wifiNetwork)
                val v4Link = linkProps?.linkAddresses?.firstOrNull { it.address is Inet4Address }
                if (v4Link != null) {
                    val ipBytes = v4Link.address.address
                    val prefix = v4Link.prefixLength.coerceIn(0, 32)
                    val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
                    val ipInt = ((ipBytes[0].toInt() and 0xFF) shl 24) or
                        ((ipBytes[1].toInt() and 0xFF) shl 16) or
                        ((ipBytes[2].toInt() and 0xFF) shl 8) or
                        (ipBytes[3].toInt() and 0xFF)
                    val bcastInt = ipInt or mask.inv()
                    val bcastBytes = byteArrayOf(
                        ((bcastInt ushr 24) and 0xFF).toByte(),
                        ((bcastInt ushr 16) and 0xFF).toByte(),
                        ((bcastInt ushr 8) and 0xFF).toByte(),
                        (bcastInt and 0xFF).toByte()
                    )
                    return WifiNetworkInfo(
                        network = wifiNetwork,
                        localIp = v4Link.address.hostAddress,
                        broadcastIp = InetAddress.getByAddress(bcastBytes).hostAddress
                    )
                }
                return WifiNetworkInfo(wifiNetwork, null, null)
            }
            WifiNetworkInfo(null, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect Wi-Fi network info", e)
            WifiNetworkInfo(null, null, null)
        }
    }

    private fun createWifiBoundSocket(wifiNetwork: Network?): DatagramSocket {
        val socket = DatagramSocket(0)
        socket.broadcast = true
        if (wifiNetwork != null) {
            try {
                wifiNetwork.bindSocket(socket)
            } catch (e: Exception) {
                Log.w(TAG, "Could not bind UDP socket to Wi-Fi network", e)
            }
        }
        return socket
    }

    private fun getOrCreateSendSocket(context: Context): DatagramSocket {
        val now = System.currentTimeMillis()
        synchronized(sendLock) {
            val existing = persistentSocket
            if (existing != null && !existing.isClosed && now - lastNetworkRefreshMs < 5000L) {
                return existing
            }
            val wifiInfo = getWifiNetworkInfo(context)
            lastNetworkRefreshMs = now
            if (existing != null && !existing.isClosed && persistentSocketNetwork == wifiInfo.network) {
                return existing
            }
            try {
                existing?.close()
            } catch (_: Exception) {
            }
            val fresh = createWifiBoundSocket(wifiInfo.network)
            persistentSocket = fresh
            persistentSocketNetwork = wifiInfo.network
            return fresh
        }
    }

    fun closePersistentSocket() {
        synchronized(sendLock) {
            try {
                persistentSocket?.close()
            } catch (_: Exception) {
            }
            persistentSocket = null
            persistentSocketNetwork = null
            lastNetworkRefreshMs = 0L
        }
    }

    private fun resolveAddress(cleanIp: String): InetAddress {
        val addr = cachedAddress
        if (addr != null && cachedIpString == cleanIp) return addr
        val resolved = InetAddress.getByName(cleanIp)
        cachedIpString = cleanIp
        cachedAddress = resolved
        return resolved
    }

    // -------------------------------------------------------------------------
    // Send a setPilot colour command (fire-and-forget, zero per-frame Binder IPC)
    // -------------------------------------------------------------------------
    fun sendColor(
        context: Context,
        bulbIp: String,
        r: Int,
        g: Int,
        b: Int,
        dimming: Int,
        ensureOn: Boolean = false
    ) {
        val cleanIp = bulbIp.trim()
        if (cleanIp.isEmpty()) return
        try {
            val json = buildSetPilotJson(r, g, b, dimming, ensureOn)
            val bytes = json.toByteArray(Charsets.UTF_8)
            val address = resolveAddress(cleanIp)
            val packet = DatagramPacket(bytes, bytes.size, address, WIZ_PORT)
            synchronized(sendLock) {
                val socket = getOrCreateSendSocket(context)
                socket.send(packet)
            }
        } catch (e: Exception) {
            Log.w(TAG, "sendColor failed for $cleanIp: ${e.message}")
            closePersistentSocket()
        }
    }

    // -------------------------------------------------------------------------
    // Network scan – broadcasts + subnet sweep over Wi-Fi with MulticastLock
    // -------------------------------------------------------------------------
    suspend fun scanNetwork(
        context: Context,
        onFound: (ip: String, mac: String, name: String) -> Unit,
        onFinished: (WifiNetworkInfo) -> Unit
    ) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val wifiInfo = getWifiNetworkInfo(appContext)
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("WizScreenSyncDiscovery")?.apply {
            setReferenceCounted(false)
        }

        val discoveredMap = ConcurrentHashMap<String, WizBulb>()

        fun recordFound(ip: String, mac: String, name: String) {
            val existing = discoveredMap[ip]
            val mergedMac = if (mac.isNotBlank() && mac != "unknown") mac else (existing?.mac ?: "unknown")
            val mergedName = when {
                name.isNotBlank() && name != "WiZ Bulb" -> name
                existing != null && existing.name.isNotBlank() && existing.name != "WiZ Bulb" -> existing.name
                else -> "WiZ Bulb"
            }
            val updated = WizBulb(ip, mergedMac, mergedName)
            discoveredMap[ip] = updated
            onFound(updated.ip, updated.mac, updated.name)
        }

        try {
            multicastLock?.acquire()

            val getPilotBytes = """{"method":"getPilot","params":{}}""".toByteArray(Charsets.UTF_8)
            val getSysConfigBytes = """{"method":"getSystemConfig","params":{}}""".toByteArray(Charsets.UTF_8)
            val localIp = wifiInfo.localIp
            val regBytes = if (localIp != null) {
                """{"method":"registration","params":{"phoneMac":"AAAAAAAAAAAA","register":false,"phoneIp":"$localIp","id":"1"}}"""
                    .toByteArray(Charsets.UTF_8)
            } else {
                null
            }

            createWifiBoundSocket(wifiInfo.network).use { socket ->
                val targets = buildList {
                    add(InetAddress.getByName(BROADCAST_ADDRESS))
                    wifiInfo.broadcastIp?.let { bcast ->
                        if (bcast != BROADCAST_ADDRESS) {
                            add(InetAddress.getByName(bcast))
                        }
                    }
                }

                // Phase 1: Send discovery broadcasts (2 rounds for UDP reliability)
                repeat(2) { round ->
                    for (addr in targets) {
                        try {
                            socket.send(DatagramPacket(getPilotBytes, getPilotBytes.size, addr, WIZ_PORT))
                            socket.send(DatagramPacket(getSysConfigBytes, getSysConfigBytes.size, addr, WIZ_PORT))
                            if (regBytes != null) {
                                socket.send(DatagramPacket(regBytes, regBytes.size, addr, WIZ_PORT))
                            }
                        } catch (e: Exception) {
                            Log.d(TAG, "Broadcast send failed to ${addr.hostAddress}: ${e.message}")
                        }
                    }
                    if (round == 0) delay(300)
                }

                // Collect broadcast replies
                collectReplies(socket, BROADCAST_PHASE_MS, ::recordFound)

                // Phase 2: If broadcasts were blocked by router (AP/broadcast isolation),
                // perform a fast /24 unicast sweep on the Wi-Fi subnet.
                if (discoveredMap.isEmpty() && localIp != null) {
                    val parts = localIp.split(".")
                    if (parts.size == 4) {
                        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                        val selfHost = parts[3].toIntOrNull()
                        Log.i(TAG, "Broadcast found 0 bulbs; running unicast sweep on $prefix.1..254")
                        for (host in 1..254) {
                            if (host == selfHost) continue
                            try {
                                val addr = InetAddress.getByName("$prefix.$host")
                                socket.send(DatagramPacket(getPilotBytes, getPilotBytes.size, addr, WIZ_PORT))
                                socket.send(DatagramPacket(getSysConfigBytes, getSysConfigBytes.size, addr, WIZ_PORT))
                            } catch (_: Exception) {
                            }
                        }
                        collectReplies(socket, SWEEP_PHASE_MS, ::recordFound)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "scanNetwork failed", e)
        } finally {
            try {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            } catch (_: Exception) {
            }
        }

        onFinished(wifiInfo)
    }

    private fun collectReplies(
        socket: DatagramSocket,
        durationMs: Long,
        onParsed: (ip: String, mac: String, name: String) -> Unit
    ) {
        val buffer = ByteArray(RECEIVE_BUFFER_SIZE)
        val receivePacket = DatagramPacket(buffer, buffer.size)
        val deadline = System.currentTimeMillis() + durationMs

        while (true) {
            val remaining = (deadline - System.currentTimeMillis()).toInt()
            if (remaining <= 0) break
            try {
                socket.soTimeout = remaining.coerceAtMost(500)
                socket.receive(receivePacket)
                val responseStr = String(receivePacket.data, 0, receivePacket.length, Charsets.UTF_8)
                val ip = receivePacket.address.hostAddress ?: continue
                parseWizResponse(responseStr, ip, onParsed)
            } catch (_: SocketTimeoutException) {
                // Keep waiting until deadline
            } catch (e: Exception) {
                Log.d(TAG, "Receive loop error: ${e.message}")
                break
            }
        }
    }

    // -------------------------------------------------------------------------
    // Probe a specific bulb IP and test R → G → B → White cycle
    // -------------------------------------------------------------------------
    suspend fun testBulb(context: Context, bulbIp: String): TestBulbResult = withContext(Dispatchers.IO) {
        val cleanIp = bulbIp.trim()
        val appContext = context.applicationContext
        val wifiInfo = getWifiNetworkInfo(appContext)

        if (cleanIp.isEmpty()) {
            return@withContext TestBulbResult.Unreachable("Enter or select a bulb IP first.")
        }
        if (wifiInfo.network == null) {
            return@withContext TestBulbResult.Unreachable(
                "Phone is not connected to Wi-Fi. Connect to the same Wi-Fi network as your WiZ bulb."
            )
        }

        // 1. Probe bulb with getPilot + getSystemConfig to check local LAN reachability
        var foundBulb: WizBulb? = null
        try {
            val addr = InetAddress.getByName(cleanIp)
            val getPilot = """{"method":"getPilot","params":{}}""".toByteArray(Charsets.UTF_8)
            val getSys = """{"method":"getSystemConfig","params":{}}""".toByteArray(Charsets.UTF_8)

            createWifiBoundSocket(wifiInfo.network).use { socket ->
                repeat(2) {
                    socket.send(DatagramPacket(getPilot, getPilot.size, addr, WIZ_PORT))
                    socket.send(DatagramPacket(getSys, getSys.size, addr, WIZ_PORT))
                    delay(120)
                }
                collectReplies(socket, 1200L) { ip, mac, name ->
                    if (ip == cleanIp || ip == addr.hostAddress) {
                        val prev = foundBulb
                        val mergedMac = if (mac.isNotBlank() && mac != "unknown") mac else (prev?.mac ?: "unknown")
                        val mergedName = if (name.isNotBlank() && name != "WiZ Bulb") name else (prev?.name ?: "WiZ Bulb")
                        foundBulb = WizBulb(ip, mergedMac, mergedName)
                    }
                }
            }
        } catch (e: Exception) {
            return@withContext TestBulbResult.Unreachable(
                "Could not reach $cleanIp (${e.message ?: "network error"})."
            )
        }

        // 2. Cycle R → G → B → White (even if getPilot didn't reply, in case one-way UDP works)
        val colors = listOf(
            Triple(255, 0, 0),
            Triple(0, 255, 0),
            Triple(0, 0, 255),
            Triple(255, 255, 255)
        )
        for ((r, g, b) in colors) {
            sendColor(appContext, cleanIp, r, g, b, 80, ensureOn = true)
            delay(550)
        }

        val bulb = foundBulb ?: return@withContext TestBulbResult.Unreachable(
            "No local reply from $cleanIp on UDP port $WIZ_PORT (phone Wi-Fi: ${wifiInfo.localIp ?: "unknown"}). " +
                "Check that the bulb is powered on, on the same Wi-Fi, Local Communication is enabled in the WiZ app, " +
                "and AP/Client Isolation is off on your router."
        )

        TestBulbResult.Success(bulb.ip, bulb.mac, bulb.name)
    }

    // -------------------------------------------------------------------------
    // Turn bulb on/off
    // -------------------------------------------------------------------------
    fun setPower(context: Context, bulbIp: String, on: Boolean) {
        val cleanIp = bulbIp.trim()
        if (cleanIp.isEmpty()) return
        try {
            val json = """{"method":"setPilot","params":{"state":${if (on) "true" else "false"}}}"""
            val bytes = json.toByteArray(Charsets.UTF_8)
            val address = InetAddress.getByName(cleanIp)
            val packet = DatagramPacket(bytes, bytes.size, address, WIZ_PORT)
            synchronized(sendLock) {
                getOrCreateSendSocket(context).send(packet)
            }
        } catch (e: Exception) {
            Log.w(TAG, "setPower failed for $cleanIp: ${e.message}")
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------
    private fun buildSetPilotJson(
        r: Int,
        g: Int,
        b: Int,
        dimming: Int,
        ensureOn: Boolean
    ): String {
        val dr = r.coerceIn(0, 255)
        val dg = g.coerceIn(0, 255)
        val db = b.coerceIn(0, 255)
        val dd = dimming.coerceIn(10, 100)
        return if (ensureOn) {
            """{"method":"setPilot","params":{"state":true,"r":$dr,"g":$dg,"b":$db,"dimming":$dd}}"""
        } else {
            """{"method":"setPilot","params":{"r":$dr,"g":$dg,"b":$db,"dimming":$dd}}"""
        }
    }

    private fun parseWizResponse(
        json: String,
        ip: String,
        onFound: (ip: String, mac: String, name: String) -> Unit
    ) {
        try {
            val root = JSONObject(json)
            val method = root.optString("method", "")
            if (method != "getPilot" &&
                method != "getSystemConfig" &&
                method != "registration" &&
                method != "syncPilot"
            ) return

            val result = root.optJSONObject("result") ?: root.optJSONObject("params") ?: return
            val mac = result.optString("mac", "").ifBlank { "unknown" }
            val name = result.optString("moduleName", "")
                .ifBlank { result.optString("roomName", "") }
                .ifBlank { result.optString("src", "") }
                .ifBlank { "WiZ Bulb" }
            onFound(ip, mac, name)
        } catch (_: Exception) {
        }
    }
}
