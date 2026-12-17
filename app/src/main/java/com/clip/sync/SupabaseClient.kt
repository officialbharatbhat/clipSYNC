package com.clip.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class IncomingClip(
    val senderId: String,
    val senderRole: String,
    val encryptedPayload: String,
    val clipHash: String
)

data class OnlineDevice(
    val deviceId: String,
    val name: String,
    val role: String,
    val lanIp: String = "",
    val batteryPct: Int = -1,
    val isCharging: Boolean = false
)

class SupabaseClient(private val scope: CoroutineScope) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val refCounter = AtomicInteger(1)
    private val socketGen = AtomicLong(0L)
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var activeTopic: String? = null
    private var heartbeatJob: Job? = null
    private val presenceMap = ConcurrentHashMap<String, OnlineDevice>()

    suspend fun pushClip(
        baseUrl: String,
        apiKey: String,
        roomId: String,
        senderId: String,
        senderRole: String,
        encryptedPayload: String,
        clipHash: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val bodyJson = JSONObject().apply {
                put("room_id", roomId)
                put("sender_id", senderId)
                put("sender_role", senderRole)
                put("payload", encryptedPayload)
                put("clip_hash", clipHash)
            }
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/rest/v1/clips")
                .addHeader("apikey", apiKey)
                .addHeader("Content-Type", "application/json")
                .addHeader("Prefer", "return=minimal")
                .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))

            if (apiKey.startsWith("eyJ")) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }

            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    Result.success(Unit)
                } else {
                    val err = resp.body?.string()?.take(200).orEmpty()
                    Result.failure(RuntimeException("HTTP ${resp.code}: $err"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pruneOldClips(
        baseUrl: String,
        apiKey: String,
        roomId: String,
        maxAgeHours: Long = 24L
    ) = withContext(Dispatchers.IO) {
        try {
            val cutoffMs = System.currentTimeMillis() - (maxAgeHours * 3_600_000L)
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val cutoffIso = URLEncoder.encode(sdf.format(Date(cutoffMs)), "UTF-8")
            val encodedRoom = URLEncoder.encode(roomId, "UTF-8")
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/rest/v1/clips?room_id=eq.$encodedRoom&created_at=lt.$cutoffIso")
                .addHeader("apikey", apiKey)
                .delete()
            if (apiKey.startsWith("eyJ")) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            http.newCall(reqBuilder.build()).execute().close()
        } catch (_: Exception) {
        }
    }

    suspend fun fetchRecentClips(
        baseUrl: String,
        apiKey: String,
        roomId: String,
        limit: Int = 3
    ): List<IncomingClip> = withContext(Dispatchers.IO) {
        val result = mutableListOf<IncomingClip>()
        try {
            val encodedRoom = URLEncoder.encode(roomId, "UTF-8")
            val sinceIso = URLEncoder.encode(java.time.Instant.now().minusSeconds(120).toString(), "UTF-8")
            val url = "${baseUrl.trimEnd('/')}/rest/v1/clips?room_id=eq.$encodedRoom&created_at=gte.$sinceIso&order=created_at.desc&limit=$limit"
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
                .addHeader("apikey", apiKey)
            if (apiKey.startsWith("eyJ")) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            val req = reqBuilder.build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val raw = resp.body?.string() ?: return@withContext emptyList()
                val arr = JSONArray(raw)
                for (i in (arr.length() - 1) downTo 0) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val payload = obj.optString("payload", "")
                    if (payload.isBlank()) continue
                    val senderId = obj.optString("sender_id", "")
                    val senderRole = obj.optString("sender_role", Prefs.ROLE_SECONDARY)
                    val clipHash = obj.optString("clip_hash", SyncCrypto.sha256(payload))
                    result.add(
                        IncomingClip(
                            senderId = senderId,
                            senderRole = senderRole,
                            encryptedPayload = payload,
                            clipHash = clipHash
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        result
    }

    suspend fun wipeRoomClips(
        baseUrl: String,
        apiKey: String,
        roomId: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val encodedRoom = URLEncoder.encode(roomId, "UTF-8")
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/rest/v1/clips?room_id=eq.$encodedRoom")
                .addHeader("apikey", apiKey)
                .addHeader("Prefer", "return=representation")
                .delete()
            if (apiKey.startsWith("eyJ")) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            http.newCall(reqBuilder.build()).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    fun connectRealtime(
        baseUrl: String,
        apiKey: String,
        roomId: String,
        myDeviceId: String,
        myDeviceName: String,
        myRole: String,
        myLanIp: String = "",
        myBatteryPct: Int = -1,
        myCharging: Boolean = false,
        onStatus: (connected: Boolean, detail: String) -> Unit,
        onPresence: (List<OnlineDevice>) -> Unit,
        onClip: (IncomingClip) -> Unit,
        onDisconnected: () -> Unit
    ) {
        disconnect()
        presenceMap.clear()
        val myGen = socketGen.incrementAndGet()
        val host = baseUrl.trimEnd('/')
            .removePrefix("https://")
            .removePrefix("http://")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
        val wsUrl = "wss://$host/realtime/v1/websocket?apikey=$encodedKey&vsn=1.0.0"
        val topic = "realtime:room_$roomId"
        activeTopic = topic
        var joinRef = ""

        val request = Request.Builder().url(wsUrl).build()
        val newSocket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (socketGen.get() != myGen) {
                    webSocket.close(1000, "stale")
                    return
                }
                joinRef = refCounter.getAndIncrement().toString()
                val joinMsg = JSONObject().apply {
                    put("topic", topic)
                    put("event", "phx_join")
                    put("ref", joinRef)
                    put("payload", JSONObject().apply {
                        put("config", JSONObject().apply {
                            put("broadcast", JSONObject().put("self", false))
                            put("presence", JSONObject().put("key", myDeviceId))
                            put("postgres_changes", JSONArray().put(JSONObject().apply {
                                put("event", "INSERT")
                                put("schema", "public")
                                put("table", "clips")
                                put("filter", "room_id=eq.$roomId")
                            }))
                        })
                        if (apiKey.startsWith("eyJ")) {
                            put("access_token", apiKey)
                        }
                    })
                }
                webSocket.send(joinMsg.toString())
                startHeartbeat(webSocket, myGen, onDisconnected)
                onStatus(true, "Connected • $roomId")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (socketGen.get() != myGen) return
                try {
                    val msg = JSONObject(text)
                    val event = msg.optString("event")
                    when (event) {
                        "postgres_changes", "INSERT" -> {
                            val payload = msg.optJSONObject("payload") ?: return
                            val record = payload.optJSONObject("data")?.optJSONObject("record")
                                ?: payload.optJSONObject("record")
                                ?: return
                            val senderId = record.optString("sender_id")
                            val senderRole = record.optString("sender_role", Prefs.ROLE_SECONDARY)
                            val encPayload = record.optString("payload")
                            val clipHash = record.optString("clip_hash")
                            if (senderId.isNotBlank() && encPayload.isNotBlank()) {
                                onClip(IncomingClip(senderId, senderRole, encPayload, clipHash))
                            }
                        }
                        "presence_state" -> {
                            val payload = msg.optJSONObject("payload") ?: return
                            presenceMap.clear()
                            parsePresenceBucket(payload, add = true)
                            onPresence(presenceMap.values.toList())
                        }
                        "presence_diff" -> {
                            val payload = msg.optJSONObject("payload") ?: return
                            payload.optJSONObject("leaves")?.let { parsePresenceBucket(it, add = false) }
                            payload.optJSONObject("joins")?.let { parsePresenceBucket(it, add = true) }
                            onPresence(presenceMap.values.toList())
                        }
                        "phx_reply" -> {
                            val replyRef = msg.optString("ref")
                            val status = msg.optJSONObject("payload")?.optString("status")
                            if (replyRef == joinRef && status == "ok") {
                                val trackMsg = JSONObject().apply {
                                    put("topic", topic)
                                    put("event", "presence")
                                    put("ref", refCounter.getAndIncrement().toString())
                                    put("payload", JSONObject().apply {
                                        put("type", "presence")
                                        put("event", "track")
                                        put("payload", JSONObject().apply {
                                            put("device_id", myDeviceId)
                                            put("name", myDeviceName)
                                            put("role", myRole)
                                            if (myLanIp.isNotBlank()) put("lan_ip", myLanIp)
                                            if (myBatteryPct >= 0) put("bat", myBatteryPct)
                                            put("chg", myCharging)
                                        })
                                    })
                                }
                                webSocket.send(trackMsg.toString())
                            } else if (replyRef == joinRef && status == "error") {
                                onStatus(false, "Channel join rejected")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socketGen.get() != myGen) return
                stopHeartbeat()
                onStatus(false, "Reconnecting...")
                onDisconnected()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socketGen.get() != myGen) return
                stopHeartbeat()
                onStatus(false, "Reconnecting...")
                onDisconnected()
            }
        })
        activeSocket = newSocket
    }

    private fun parsePresenceBucket(bucket: JSONObject, add: Boolean) {
        val keys = bucket.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!add) {
                presenceMap.remove(key)
                continue
            }
            val metas = bucket.optJSONObject(key)?.optJSONArray("metas") ?: continue
            if (metas.length() > 0) {
                val meta = metas.optJSONObject(0) ?: continue
                val id = meta.optString("device_id", key)
                val name = meta.optString("name", id)
                val role = meta.optString("role", Prefs.ROLE_SECONDARY)
                val lanIp = meta.optString("lan_ip", "")
                val bat = meta.optInt("bat", -1)
                val chg = meta.optBoolean("chg", false)
                presenceMap[key] = OnlineDevice(id, name, role, lanIp, bat, chg)
            }
        }
    }

    private fun startHeartbeat(ws: WebSocket, myGen: Long, onDead: () -> Unit) {
        stopHeartbeat()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && socketGen.get() == myGen) {
                delay(20_000L)
                if (socketGen.get() != myGen) break
                val hb = JSONObject().apply {
                    put("topic", "phoenix")
                    put("event", "heartbeat")
                    put("payload", JSONObject())
                    put("ref", refCounter.getAndIncrement().toString())
                }
                val sent = ws.send(hb.toString())
                if (!sent && socketGen.get() == myGen) {
                    onDead()
                    break
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    fun updatePresence(myDeviceId: String, myDeviceName: String, myRole: String, myLanIp: String = "", myBatteryPct: Int = -1, myCharging: Boolean = false) {
        val ws = activeSocket ?: return
        val topic = activeTopic ?: return
        try {
            val trackMsg = JSONObject().apply {
                put("topic", topic)
                put("event", "presence")
                put("ref", refCounter.getAndIncrement().toString())
                put("payload", JSONObject().apply {
                    put("type", "presence")
                    put("event", "track")
                    put("payload", JSONObject().apply {
                        put("device_id", myDeviceId)
                        put("name", myDeviceName)
                        put("role", myRole)
                        if (myLanIp.isNotBlank()) put("lan_ip", myLanIp)
                        if (myBatteryPct >= 0) put("bat", myBatteryPct)
                        put("chg", myCharging)
                    })
                })
            }
            ws.send(trackMsg.toString())
        } catch (_: Exception) {
        }
    }

    fun disconnect() {
        socketGen.incrementAndGet()
        stopHeartbeat()
        val old = activeSocket
        activeSocket = null
        old?.close(1000, "replaced")
    }
}
