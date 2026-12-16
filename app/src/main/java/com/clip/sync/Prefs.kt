package com.clip.sync

import android.content.Context
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID

data class ClipItem(
    val text: String,
    val sourceRole: String,
    val timestamp: Long,
    val outgoing: Boolean,
    val type: String = ClipEnvelope.TYPE_TEXT,
    val senderName: String = ""
)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("clipsync_prefs", Context.MODE_PRIVATE)

    companion object {
        const val ROLE_PRIMARY = "PRIMARY"
        const val ROLE_SECONDARY = "SECONDARY"
        const val MODE_HUB = "HUB"
        const val MODE_ALL = "ALL"
        const val DEFAULT_URL = ""
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }

    var supabaseUrl: String
        get() = sp.getString("supabase_url", DEFAULT_URL)?.trim().orEmpty().ifEmpty { DEFAULT_URL }
        set(v) = sp.edit().putString("supabase_url", v.trim().trimEnd('/')).apply()

    var supabaseKey: String
        get() = sp.getString("supabase_key", "")?.trim().orEmpty()
        set(v) = sp.edit().putString("supabase_key", v.trim()).apply()

    var roomId: String
        get() {
            val existing = sp.getString("room_id", null)
            if (!existing.isNullOrBlank()) return existing
            val generated = "ROOM-" + randomCode(6)
            sp.edit().putString("room_id", generated).apply()
            return generated
        }
        set(v) = sp.edit().putString("room_id", v.trim()).apply()

    var secretKey: String
        get() {
            val existing = sp.getString("secret_key", null)
            if (!existing.isNullOrBlank()) return existing
            val generated = randomCode(16)
            sp.edit().putString("secret_key", generated).apply()
            return generated
        }
        set(v) = sp.edit().putString("secret_key", v.trim()).apply()

    val deviceId: String
        get() {
            val existing = sp.getString("device_id", null)
            if (!existing.isNullOrBlank()) return existing
            val cleanModel = Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val id = "$cleanModel-${UUID.randomUUID().toString().take(8)}"
            sp.edit().putString("device_id", id).apply()
            return id
        }

    var deviceName: String
        get() = sp.getString("device_name", null)?.trim()?.takeIf { it.isNotEmpty() }
            ?: Build.MODEL.ifBlank { "Android" }
        set(v) = sp.edit().putString("device_name", v.trim()).apply()

    var deviceRole: String
        get() = sp.getString("device_role", ROLE_PRIMARY) ?: ROLE_PRIMARY
        set(v) = sp.edit().putString("device_role", v).apply()

    var syncMode: String
        get() = sp.getString("sync_mode", MODE_HUB) ?: MODE_HUB
        set(v) = sp.edit().putString("sync_mode", v).apply()

    var targetDeviceId: String
        get() = sp.getString("target_device_id", "") ?: ""
        set(v) = sp.edit().putString("target_device_id", v).apply()

    var ghostMode: Boolean
        get() = sp.getBoolean("ghost_mode", false)
        set(v) = sp.edit().putBoolean("ghost_mode", v).apply()

    var cleanUrls: Boolean
        get() = sp.getBoolean("clean_urls", true)
        set(v) = sp.edit().putBoolean("clean_urls", v).apply()

    var autoCopy: Boolean
        get() = sp.getBoolean("auto_copy", true)
        set(v) = sp.edit().putBoolean("auto_copy", v).apply()

    var showNotification: Boolean
        get() = sp.getBoolean("show_notification", true)
        set(v) = sp.edit().putBoolean("show_notification", v).apply()

    var showPopup: Boolean
        get() = sp.getBoolean("show_popup", false)
        set(v) = sp.edit().putBoolean("show_popup", v).apply()

    var skipSensitive: Boolean
        get() = sp.getBoolean("skip_sensitive", true)
        set(v) = sp.edit().putBoolean("skip_sensitive", v).apply()

    var autoCapture: Boolean
        get() = sp.getBoolean("auto_capture", true)
        set(v) = sp.edit().putBoolean("auto_capture", v).apply()

    var autoCleanCloud: Boolean
        get() = sp.getBoolean("auto_clean_cloud", true)
        set(v) = sp.edit().putBoolean("auto_clean_cloud", v).apply()

    var autoStartOnBoot: Boolean
        get() = sp.getBoolean("auto_start_boot", true)
        set(v) = sp.edit().putBoolean("auto_start_boot", v).apply()

    var autoGhostOtp: Boolean
        get() = sp.getBoolean("auto_ghost_otp", true)
        set(v) = sp.edit().putBoolean("auto_ghost_otp", v).apply()

    var autoHandoffLinks: Boolean
        get() = sp.getBoolean("auto_handoff_links", false)
        set(v) = sp.edit().putBoolean("auto_handoff_links", v).apply()

    var autoSaveImages: Boolean
        get() = sp.getBoolean("auto_save_images", true)
        set(v) = sp.edit().putBoolean("auto_save_images", v).apply()

    var autoForwardOtp: Boolean
        get() = sp.getBoolean("auto_forward_otp", true)
        set(v) = sp.edit().putBoolean("auto_forward_otp", v).apply()

    var autoTypeOtp: Boolean
        get() = sp.getBoolean("auto_type_otp", false)
        set(v) = sp.edit().putBoolean("auto_type_otp", v).apply()

    var scratchpadText: String
        get() = sp.getString("scratchpad_text", "") ?: ""
        set(v) = sp.edit().putString("scratchpad_text", v).apply()

    var autoSyncScreenshots: Boolean
        get() = sp.getBoolean("auto_sync_screenshots", true)
        set(v) = sp.edit().putBoolean("auto_sync_screenshots", v).apply()

    var lanTurbo: Boolean
        get() = sp.getBoolean("lan_turbo", true)
        set(v) = sp.edit().putBoolean("lan_turbo", v).apply()

    var blockedApps: String
        get() = sp.getString("blocked_apps", "keepass,bitwarden,1password,proton.pass") ?: ""
        set(v) = sp.edit().putString("blocked_apps", v.trim()).apply()

    var serviceEnabled: Boolean
        get() = sp.getBoolean("service_enabled", false)
        set(v) = sp.edit().putBoolean("service_enabled", v).apply()

    fun isConfigured(): Boolean =
        supabaseUrl.startsWith("https://") &&
            supabaseKey.isNotBlank() &&
            roomId.isNotBlank() &&
            secretKey.length >= 6

    fun exportPairingCode(): String {
        val json = JSONObject().apply {
            put("u", supabaseUrl)
            put("k", supabaseKey)
            put("r", roomId)
            put("s", secretKey)
        }.toString()
        val b64 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "clipsync://$b64"
    }

    fun importPairingCode(raw: String): Boolean {
        return try {
            val clean = raw.trim().removePrefix("clipsync://")
            val decoded = String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
            val json = JSONObject(decoded)
            val u = json.optString("u").trim()
            val k = json.optString("k").trim()
            val r = json.optString("r").trim()
            val s = json.optString("s").trim()
            if (u.startsWith("https://") && k.isNotBlank() && r.isNotBlank() && s.length >= 6) {
                supabaseUrl = u
                supabaseKey = k
                roomId = r
                secretKey = s
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun addHistory(item: ClipItem) {
        val list = getHistory().toMutableList()
        if (item.type != ClipEnvelope.TYPE_IMAGE) {
            list.removeAll { it.text == item.text && it.type == item.type }
        }
        list.add(0, item)
        // Keep max 20 items (and max 3 images so SharedPreferences stays tiny)
        var imgCount = 0
        val filtered = list.filter {
            if (it.type == ClipEnvelope.TYPE_IMAGE) {
                imgCount++
                imgCount <= 3
            } else true
        }.take(20)

        val arr = JSONArray()
        for (c in filtered) {
            arr.put(JSONObject().apply {
                put("text", c.text)
                put("role", c.sourceRole)
                put("ts", c.timestamp)
                put("out", c.outgoing)
                put("type", c.type)
                put("name", c.senderName)
            })
        }
        sp.edit().putString("history_json", arr.toString()).apply()
    }

    fun getHistory(): List<ClipItem> {
        val raw = sp.getString("history_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ClipItem(
                    text = o.optString("text"),
                    sourceRole = o.optString("role", ROLE_SECONDARY),
                    timestamp = o.optLong("ts", 0L),
                    outgoing = o.optBoolean("out", false),
                    type = o.optString("type", ClipEnvelope.TYPE_TEXT),
                    senderName = o.optString("name", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearHistory() {
        sp.edit().remove("history_json").apply()
    }

    fun clearAllClips() {
        sp.edit().remove("history_json").remove("pinned_json").apply()
    }

    fun getPinned(): List<String> {
        val raw = sp.getString("pinned_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isPinned(text: String): Boolean = getPinned().contains(text)

    fun togglePin(text: String): Boolean {
        val list = getPinned().toMutableList()
        val pinnedNow = if (list.contains(text)) {
            list.remove(text)
            false
        } else {
            list.add(0, text)
            true
        }
        val arr = JSONArray()
        list.take(30).forEach { arr.put(it) }
        sp.edit().putString("pinned_json", arr.toString()).apply()
        return pinnedNow
    }

    private fun randomCode(len: Int): String {
        val rng = SecureRandom()
        return buildString(len) {
            repeat(len) { append(ALPHABET[rng.nextInt(ALPHABET.length)]) }
        }
    }
}
