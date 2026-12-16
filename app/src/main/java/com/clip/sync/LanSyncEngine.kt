package com.clip.sync

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

data class LanPeer(
    val deviceId: String,
    val name: String,
    val role: String,
    val ip: String,
    val tcpPort: Int,
    val lastSeenMs: Long,
    val batteryPct: Int = -1,
    val isCharging: Boolean = false
)

class LanSyncEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val UDP_PORT = 48912
        private const val TCP_PORT = 48913
        private const val MAX_UDP_BYTES = 60_000
        private const val MAX_TCP_BYTES = 16_000_000
        private const val PEER_TTL_MS = 50_000L
    }

    private var udpJob: Job? = null
    private var tcpJob: Job? = null
    private var beaconJob: Job? = null

    @Volatile private var rxUdpSocket: DatagramSocket? = null
    @Volatile private var rxTcpServer: ServerSocket? = null
    @Volatile private var activeRoomId: String? = null
    @Volatile private var localDeviceId: String = ""
    @Volatile private var localDeviceName: String = ""
    @Volatile private var localRole: String = Prefs.ROLE_SECONDARY

    private var multicastLock: WifiManager.MulticastLock? = null
    private val peers = ConcurrentHashMap<String, LanPeer>()
    private var onPeersChangedCallback: ((List<OnlineDevice>) -> Unit)? = null
    private var batteryProvider: (() -> Pair<Int, Boolean>)? = null

    fun startListening(
        roomId: String,
        myDeviceId: String,
        myDeviceName: String,
        myRole: String,
        batteryInfo: () -> Pair<Int, Boolean>,
        onPeersChanged: (List<OnlineDevice>) -> Unit,
        onClip: (IncomingClip) -> Unit
    ) {
        localDeviceId = myDeviceId
        localDeviceName = myDeviceName
        localRole = myRole
        batteryProvider = batteryInfo
        onPeersChangedCallback = onPeersChanged

        if (activeRoomId == roomId && udpJob?.isActive == true && tcpJob?.isActive == true) {
            sendHelloBeacon(roomId)
            return
        }
        stop()
        activeRoomId = roomId
        acquireMulticastLock()

        // 1. UDP listener for peer discovery beacons + legacy small clip packets
        udpJob = scope.launch(Dispatchers.IO) {
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(UDP_PORT))
                }
                rxUdpSocket = sock
                val buf = ByteArray(MAX_UDP_BYTES)
                while (isActive && !sock.isClosed) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val raw = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    try {
                        val obj = JSONObject(raw)
                        if (obj.optString("room_id") != roomId) continue
                        val senderId = obj.optString("sender_id")
                        if (senderId.isBlank() || senderId == localDeviceId) continue

                        val kind = obj.optString("k", "clip")
                        if (kind == "hello" || kind == "hello_ack") {
                            val ip = pkt.address?.hostAddress.orEmpty()
                            val tcpPort = obj.optInt("tcp_port", TCP_PORT)
                            val name = obj.optString("name", senderId)
                            val role = obj.optString("role", Prefs.ROLE_SECONDARY)
                            val bat = obj.optInt("bat", -1)
                            val chg = obj.optBoolean("chg", false)
                            if (ip.isNotBlank()) {
                                peers[senderId] = LanPeer(senderId, name, role, ip, tcpPort, System.currentTimeMillis(), bat, chg)
                                notifyPeersChanged()
                                if (kind == "hello") {
                                    sendHelloReply(roomId, pkt.address)
                                }
                            }
                        } else {
                            val senderRole = obj.optString("sender_role", Prefs.ROLE_SECONDARY)
                            val encPayload = obj.optString("payload")
                            val clipHash = obj.optString("clip_hash")
                            if (encPayload.isNotBlank()) {
                                onClip(IncomingClip(senderId, senderRole, encPayload, clipHash))
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 2. TCP server for fast reliable text AND screenshot/image transfers on same Wi-Fi
        tcpJob = scope.launch(Dispatchers.IO) {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(TCP_PORT))
                }
                rxTcpServer = server
                while (isActive && !server.isClosed) {
                    val client = server.accept()
                    scope.launch(Dispatchers.IO) {
                        handleTcpClient(client, roomId, onClip)
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 3. Periodic discovery beacon (every 12s) + stale peer pruning
        beaconJob = scope.launch(Dispatchers.IO) {
            while (isActive && activeRoomId == roomId) {
                pruneStalePeers()
                sendHelloBeacon(roomId)
                delay(20_000L)
            }
        }
    }

    private fun handleTcpClient(client: Socket, roomId: String, onClip: (IncomingClip) -> Unit) {
        try {
            client.soTimeout = 10_000
            client.use { sock ->
                val dis = DataInputStream(sock.getInputStream())
                val len = dis.readInt()
                if (len <= 0 || len > MAX_TCP_BYTES) return
                val buf = ByteArray(len)
                dis.readFully(buf)
                val obj = JSONObject(String(buf, Charsets.UTF_8))
                if (obj.optString("room_id") != roomId) return
                val senderId = obj.optString("sender_id")
                val senderRole = obj.optString("sender_role", Prefs.ROLE_SECONDARY)
                val encPayload = obj.optString("payload")
                val clipHash = obj.optString("clip_hash")
                if (senderId.isNotBlank() && senderId != localDeviceId && encPayload.isNotBlank()) {
                    // Refresh peer entry from incoming TCP sender IP
                    val ip = sock.inetAddress?.hostAddress.orEmpty()
                    if (ip.isNotBlank()) {
                        val name = obj.optString("sender_name", peers[senderId]?.name ?: senderId)
                        peers[senderId] = LanPeer(senderId, name, senderRole, ip, TCP_PORT, System.currentTimeMillis())
                        notifyPeersChanged()
                    }
                    // Send 1-byte ACK before dispatching so sender knows LAN delivery succeeded
                    val dos = DataOutputStream(sock.getOutputStream())
                    dos.writeByte(1)
                    dos.flush()
                    onClip(IncomingClip(senderId, senderRole, encPayload, clipHash))
                }
            }
        } catch (_: Exception) {
        }
    }

    fun getLocalWifiIpv4(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            var fallback = ""
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val n = iface.name.lowercase()
                if (n.startsWith("tun") || n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("ppp")) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) {
                        val ip = a.hostAddress.orEmpty()
                        if (n.startsWith("wlan") || n.startsWith("ap")) return ip
                        if (fallback.isEmpty()) fallback = ip
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            ""
        }
    }

    fun registerPresencePeer(deviceId: String, name: String, role: String, lanIp: String, bat: Int = -1, chg: Boolean = false, tcpPort: Int = TCP_PORT) {
        if (deviceId.isBlank() || deviceId == localDeviceId || lanIp.isBlank()) return
        val myIp = getLocalWifiIpv4()
        if (myIp.isNotBlank() && sameSubnet24(myIp, lanIp)) {
            peers[deviceId] = LanPeer(deviceId, name, role, lanIp, tcpPort, System.currentTimeMillis(), bat, chg)
            notifyPeersChanged()
        }
    }

    private fun sameSubnet24(ip1: String, ip2: String): Boolean {
        val p1 = ip1.split(".")
        val p2 = ip2.split(".")
        return p1.size == 4 && p2.size == 4 && p1[0] == p2[0] && p1[1] == p2[1] && p1[2] == p2[2]
    }

    fun pingNow() {
        val room = activeRoomId ?: return
        scope.launch(Dispatchers.IO) {
            sendHelloBeacon(room)
        }
    }

    fun getActivePeers(): List<LanPeer> {
        pruneStalePeers()
        return peers.values.toList()
    }

    fun hasPeer(deviceId: String): Boolean {
        pruneStalePeers()
        return peers.containsKey(deviceId)
    }

    suspend fun sendDirectOverLan(
        roomId: String,
        senderId: String,
        senderName: String,
        senderRole: String,
        encryptedPayload: String,
        clipHash: String,
        targetDeviceId: String,
        syncMode: String
    ): Int = withContext(Dispatchers.IO) {
        val active = getActivePeers()
        if (active.isEmpty()) return@withContext 0

        val eligible = active.filter { peer ->
            when {
                targetDeviceId.isNotBlank() -> peer.deviceId == targetDeviceId
                syncMode == Prefs.MODE_HUB && senderRole == Prefs.ROLE_SECONDARY -> peer.role == Prefs.ROLE_PRIMARY
                else -> true
            }
        }
        if (eligible.isEmpty()) return@withContext 0

        val frameBytes = JSONObject().apply {
            put("room_id", roomId)
            put("sender_id", senderId)
            put("sender_name", senderName)
            put("sender_role", senderRole)
            put("payload", encryptedPayload)
            put("clip_hash", clipHash)
        }.toString().toByteArray(Charsets.UTF_8)
        if (frameBytes.size > MAX_TCP_BYTES) return@withContext 0

        var delivered = 0
        for (peer in eligible) {
            try {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(peer.ip, peer.tcpPort), 1_000)
                    sock.soTimeout = 10_000
                    val dos = DataOutputStream(sock.getOutputStream())
                    dos.writeInt(frameBytes.size)
                    dos.write(frameBytes)
                    dos.flush()
                    val ack = DataInputStream(sock.getInputStream()).readByte().toInt()
                    if (ack == 1) {
                        delivered++
                    }
                }
            } catch (_: Exception) {
                // Peer unreachable on LAN; remove so future sends fall back to cloud instantly
                peers.remove(peer.deviceId)
                notifyPeersChanged()
            }
        }
        delivered
    }

    private fun sendHelloBeacon(roomId: String) {
        try {
            val msg = JSONObject().apply {
                put("k", "hello")
                put("room_id", roomId)
                put("sender_id", localDeviceId)
                put("name", localDeviceName)
                put("role", localRole)
                put("tcp_port", TCP_PORT)
                val (bat, chg) = batteryProvider?.invoke() ?: (-1 to false)
                if (bat >= 0) put("bat", bat)
                put("chg", chg)
            }.toString().toByteArray(Charsets.UTF_8)

            val targets = linkedSetOf<InetAddress>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces != null && ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    for (ia in iface.interfaceAddresses) {
                        val bcast = ia.broadcast
                        if (bcast is Inet4Address) targets.add(bcast)
                    }
                }
            } catch (_: Exception) {
            }
            try {
                targets.add(InetAddress.getByName("255.255.255.255"))
            } catch (_: Exception) {
            }

            DatagramSocket().use { sock ->
                sock.broadcast = true
                for (addr in targets) {
                    try {
                        sock.send(DatagramPacket(msg, msg.size, addr, UDP_PORT))
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun sendHelloReply(roomId: String, targetAddr: InetAddress) {
        try {
            val msg = JSONObject().apply {
                put("k", "hello_ack")
                put("room_id", roomId)
                put("sender_id", localDeviceId)
                put("name", localDeviceName)
                put("role", localRole)
                put("tcp_port", TCP_PORT)
                val (bat, chg) = batteryProvider?.invoke() ?: (-1 to false)
                if (bat >= 0) put("bat", bat)
                put("chg", chg)
            }.toString().toByteArray(Charsets.UTF_8)
            DatagramSocket().use { sock ->
                sock.send(DatagramPacket(msg, msg.size, targetAddr, UDP_PORT))
            }
        } catch (_: Exception) {
        }
    }

    private fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        var removed = false
        val it = peers.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now - entry.value.lastSeenMs > PEER_TTL_MS) {
                it.remove()
                removed = true
            }
        }
        if (removed) notifyPeersChanged()
    }

    private fun notifyPeersChanged() {
        val list = peers.values.map { OnlineDevice(it.deviceId, it.name, it.role, it.ip, it.batteryPct, it.isCharging) }
        onPeersChangedCallback?.invoke(list)
    }

    private fun acquireMulticastLock() {
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wm?.createMulticastLock("clipSYNC_LAN")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        } catch (_: Exception) {
        }
    }

    private fun releaseMulticastLock() {
        try {
            multicastLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    fun stop() {
        activeRoomId = null
        beaconJob?.cancel()
        beaconJob = null
        udpJob?.cancel()
        udpJob = null
        tcpJob?.cancel()
        tcpJob = null
        try {
            rxUdpSocket?.close()
        } catch (_: Exception) {
        }
        rxUdpSocket = null
        try {
            rxTcpServer?.close()
        } catch (_: Exception) {
        }
        rxTcpServer = null
        peers.clear()
        releaseMulticastLock()
    }
}
